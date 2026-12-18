package io.icp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/downloads")
@Transactional(readOnly = true)
class DownloadController {
    static final String PERMISSION = "icp:file:download";
    private static final MediaType APK =
            MediaType.parseMediaType("application/vnd.android.package-archive");
    private static final CacheControl PRIVATE = CacheControl.noStore().cachePrivate();

    private record PackageFile(String name, String permission) {}

    private static final Map<String, PackageFile> PACKAGES = Map.of(
            "ledger", new PackageFile("icp-ledger.apk", "ledger:book:read"),
            "weight", new PackageFile("icp-weight.apk", MemberApps.WEIGHT));

    private final TenantAccess access;
    private final AppCatalog catalog;
    private final Path directory;

    DownloadController(
            TenantAccess access,
            AppCatalog catalog,
            @Value("${icp.downloads.directory:../private/apks}") Path directory) {
        this.access = access;
        this.catalog = catalog;
        this.directory = directory;
    }

    record Download(String code, String nameZh, String nameEn, String fileName, long sizeBytes) {}

    private List<String> authorize(UUID tenantId, CurrentUser user) {
        access.identify(tenantId, user);
        var granted = access.permissions(tenantId, user.id());
        if (!granted.contains(PERMISSION)) throw CatalogStore.denied();
        return granted;
    }

    private long availableSize(PackageFile file) {
        var path = directory.resolve(file.name());
        try {
            var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attrs.isRegularFile() && Files.isReadable(path) ? attrs.size() : 0;
        } catch (IOException missing) {
            return 0;
        }
    }

    @GetMapping
    ResponseEntity<List<Download>> list(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        var granted = authorize(tenantId, user);
        var result = new ArrayList<Download>();
        for (var app : catalog.list(false)) {
            var file = PACKAGES.get(app.code());
            if (file == null || !granted.contains(file.permission())) continue;
            long size = availableSize(file);
            if (size > 0)
                result.add(new Download(app.code(), app.nameZh(), app.nameEn(), file.name(), size));
        }
        return ResponseEntity.ok().cacheControl(PRIVATE).body(result);
    }

    @GetMapping("/{code}")
    ResponseEntity<InputStreamResource> download(
            @PathVariable UUID tenantId,
            @PathVariable String code,
            @AuthenticationPrincipal CurrentUser user) {
        var granted = authorize(tenantId, user);
        var file = PACKAGES.get(code);
        if (file == null) throw CatalogStore.missing();
        if (!granted.contains(file.permission())) throw CatalogStore.denied();
        catalog.requireApp(code);
        long size = availableSize(file);
        if (size == 0) throw CatalogStore.missing();

        var path = directory.resolve(file.name());
        var attachment = ContentDisposition.attachment().filename(file.name()).build();
        return ResponseEntity.ok()
                .cacheControl(PRIVATE)
                .contentType(APK)
                .contentLength(size)
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment.toString())
                .body(new InputStreamResource(() -> Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)));
    }
}
