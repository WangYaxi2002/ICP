package io.icp;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

final class RuleValues {
    private RuleValues() {}

    static void requireMove(boolean valid) {
        if (!valid) throw new ApiException(HttpStatus.BAD_REQUEST, "GAME_INVALID_MOVE");
    }

    static void requirePhase(boolean valid) {
        if (!valid) throw new ApiException(HttpStatus.CONFLICT, "GAME_ACTION_UNAVAILABLE");
    }

    static void requireActor(boolean valid) {
        if (!valid) throw new ApiException(HttpStatus.FORBIDDEN, "GAME_ACTION_DENIED");
    }

    static int integer(Object value, int min, int max) {
        requireMove(value instanceof Number);
        double number = ((Number)value).doubleValue();
        requireMove(number >= min && number <= max && number == Math.rint(number));
        return (int)number;
    }

    static int number(Map<String,Object> state, String key) {
        return ((Number)state.get(key)).intValue();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> rows(Map<String,Object> state, String key) {
        return (List<Map<String,Object>>)state.get(key);
    }

    @SuppressWarnings("unchecked")
    static List<String> strings(Map<String,Object> state, String key) {
        return (List<String>)state.get(key);
    }
}
