package io.icp;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/games")
class GameRoomApi {
    private final GameRooms rooms;

    GameRoomApi(GameRooms rooms) {
        this.rooms = rooms;
    }

    @GetMapping("/rooms")
    List<GameRooms.RoomView> list(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) String game) {
        return rooms.list(tenantId, user, game);
    }

    @PostMapping("/rooms")
    GameRooms.RoomView create(
            @PathVariable UUID tenantId,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody GameRooms.Create body) {
        return rooms.create(tenantId, user, body);
    }

    @GetMapping("/reports")
    List<GameRooms.Report> history(
            @PathVariable UUID tenantId, @AuthenticationPrincipal CurrentUser user) {
        return rooms.reports(tenantId, null, user);
    }

    @GetMapping("/rooms/{id}/preview")
    GameRooms.RoomView preview(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        return rooms.preview(tenantId, id, user);
    }

    @GetMapping("/rooms/{id}")
    GameRooms.RoomView details(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        return rooms.details(tenantId, id, user);
    }

    @GetMapping("/rooms/{id}/reports")
    List<GameRooms.Report> reports(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        return rooms.reports(tenantId, id, user);
    }

    @PatchMapping("/rooms/{id}")
    GameRooms.RoomView edit(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody GameRooms.Change body) {
        return rooms.edit(tenantId, id, user, body);
    }

    @PostMapping("/rooms/{id}/join")
    GameRooms.RoomView join(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody(required = false) GameRooms.Join body) {
        return rooms.join(tenantId, id, user, body);
    }

    @PostMapping("/rooms/{id}/start")
    GameRooms.RoomView start(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        return rooms.start(tenantId, id, user);
    }

    @PostMapping("/rooms/{id}/actions")
    GameRooms.RoomView act(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user,
            @RequestBody GameRooms.Action body) {
        return rooms.act(tenantId, id, user, body);
    }

    @PostMapping("/rooms/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(
            @PathVariable UUID tenantId,
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser user) {
        rooms.leave(tenantId, id, user);
    }
}
