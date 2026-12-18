package io.icp;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import tools.jackson.databind.JsonNode;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@Transactional
class AppCatalogController {
    private final AppCatalog catalog;
    private final PlatformGate platform;
    private final TenantAccess access;

    AppCatalogController(AppCatalog catalog, PlatformGate platform, TenantAccess access) {
        this.catalog = catalog;
        this.platform = platform;
        this.access = access;
    }

    @GetMapping("/apps/catalog")
    List<AppCatalog.App> enabledApps(@AuthenticationPrincipal CurrentUser user) {
        var permissions = access.launcherPermissions(user);
        return catalog.list(false).stream()
                .filter(app -> switch (app.code()) {
                    case "games" -> permissions.contains("games:room:play");
                    case "weight" -> permissions.contains("weight:journal:use");
                    case "ledger" -> permissions.contains("ledger:book:read");
                    default -> false;
                })
                .toList();
    }

    @GetMapping("/platform/apps")
    List<AppCatalog.App> allApps(@AuthenticationPrincipal CurrentUser user) {
        platform.require(user);
        return catalog.list(true);
    }

    @PutMapping("/platform/apps/{code}")
    AppCatalog.App editApp(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable String code,
            @RequestBody JsonNode body) {
        platform.require(user);
        catalog.update(code, null, edit(body), user.id());
        return catalog.list(true).stream()
                .filter(app -> app.code().equals(code))
                .findFirst()
                .orElseThrow(CatalogStore::missing);
    }

    @PutMapping("/platform/apps/games/games/{kind}")
    AppCatalog.Game editGame(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable String kind,
            @RequestBody JsonNode body) {
        platform.require(user);
        var edit = edit(body);
        catalog.update(kind, "games", edit, user.id());
        return new AppCatalog.Game(
                kind, edit.nameZh(), edit.nameEn(), edit.enabled(), edit.sortOrder());
    }

    private static AppCatalog.Edit edit(JsonNode body) {
        var enabled = body.path("enabled");
        var order = body.path("sortOrder");
        if (!enabled.isBoolean() || !order.isIntegralNumber() || !order.canConvertToInt()) {
            throw CatalogStore.invalid();
        }
        return new AppCatalog.Edit(
                label(body.path("nameZh")),
                label(body.path("nameEn")),
                enabled.booleanValue(),
                order.intValue());
    }

    private static String label(JsonNode field) {
        if (!field.isString()) throw CatalogStore.invalid();
        String label = field.stringValue().strip();
        if (label.isEmpty()
                || label.codePointCount(0, label.length()) > 100
                || label.codePoints().anyMatch(Character::isISOControl)) {
            throw CatalogStore.invalid();
        }
        return label;
    }
}
