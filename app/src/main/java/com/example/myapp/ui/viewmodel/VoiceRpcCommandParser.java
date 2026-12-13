package com.example.myapp.ui.viewmodel;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Tách biệt rõ lệnh điều khiển thiết bị (bơm/đèn) với câu hỏi tư vấn nông nghiệp.
 * Câu hỏi/tư vấn chứa từ khóa như "tưới nước" hoặc "bật đèn" sẽ trả về null để gửi tới Gemini.
 */
public final class VoiceRpcCommandParser {

    public static final String METHOD_PUMP = "setPump";
    public static final String METHOD_LIGHT = "setLight";

    private static final Pattern QUESTION_OR_ADVISORY_PATTERN = Pattern.compile(
            "(?:^|\\s)(?:"
                    + "tư vấn|hướng dẫn|cách|lịch|quy trình|kỹ thuật|kinh nghiệm|"
                    + "khi nào|lúc nào|bao nhiêu|bao lâu|mấy lần|tại sao|vì sao|"
                    + "như thế nào|thế nào|ra sao|làm sao|có nên|có cần|nên|"
                    + "phải không|được không|hay không|hay là|sao không|"
                    + "đừng|chớ|không nên|chưa cần|không phải|không được|"
                    + "không bật|không mở|không tắt|không tưới|chưa bật|chưa tắt|"
                    + "tác dụng|ảnh hưởng|nguyên nhân|bón phân|giai đoạn|triệu chứng|bệnh"
                    + ")(?:\\s|$)"
    );

    private static final Pattern TRAILING_QUESTION_WORD = Pattern.compile(
            ".*\\s(?:không|chưa|nhỉ|à|hả|vậy)$"
    );

    private static final Pattern PUMP_ON_EXPLICIT = Pattern.compile(
            "(?:^|\\s)(?:bật|mở)\\s+(?:hệ thống\\s+)?(?:máy\\s+)?bơm(?:\\s+tưới(?:\\s+nước)?)?(?:\\s|$)"
    );
    private static final Pattern PUMP_OFF_EXPLICIT = Pattern.compile(
            "(?:^|\\s)(?:tắt|khóa|ngắt|dừng|ngừng)\\s+(?:hệ thống\\s+)?(?:máy\\s+)?bơm(?:\\s+tưới(?:\\s+nước)?)?(?:\\s|$)"
    );
    private static final Pattern LIGHT_ON_EXPLICIT = Pattern.compile(
            "(?:^|\\s)(?:bật|mở)\\s+(?:hệ thống\\s+)?đèn(?:\\s+(?:chiếu\\s+sáng|vườn|khu\\s+vực(?:\\s+canh\\s+tác)?))?(?:\\s|$)"
    );
    private static final Pattern LIGHT_OFF_EXPLICIT = Pattern.compile(
            "(?:^|\\s)(?:tắt|khóa|ngắt|dừng|ngừng)\\s+(?:hệ thống\\s+)?đèn(?:\\s+(?:chiếu\\s+sáng|vườn|khu\\s+vực(?:\\s+canh\\s+tác)?))?(?:\\s|$)"
    );

    private static final Pattern LEADING_POLITE = Pattern.compile(
            "^(?:hãy|vui lòng|làm ơn|giúp tôi|cho tôi|nhờ|ơi|trợ lý ơi|app ơi|bạn ơi)\\s+"
    );
    private static final Pattern TRAILING_POLITE = Pattern.compile(
            "\\s+(?:ngay|đi|nhé|nha|giúp tôi|giúp|giùm tôi|giùm|cho tôi|với|lên|xuống|bây giờ|lúc này|ạ)$"
    );

    private static final Pattern DIRECT_IRRIGATE_ON = Pattern.compile(
            "^(?:(?:bật|mở|bắt đầu)\\s+tưới(?:\\s+nước)?|tưới\\s+nước)$"
    );
    private static final Pattern DIRECT_IRRIGATE_OFF = Pattern.compile(
            "^(?:ngừng|dừng|tắt|khóa|ngắt)\\s+tưới(?:\\s+nước)?$"
    );

    public static final class VoiceRpcCommand {
        public final String method;
        public final boolean state;
        public final String actionLabel;

        public VoiceRpcCommand(String method, boolean state, String actionLabel) {
            this.method = method;
            this.state = state;
            this.actionLabel = actionLabel;
        }
    }

    private VoiceRpcCommandParser() {
    }

    public static VoiceRpcCommand parse(String rawText) {
        if (rawText == null) {
            return null;
        }
        String trimmed = rawText.trim();
        if (trimmed.isEmpty() || trimmed.contains("?")) {
            return null;
        }

        String normalized = trimmed.toLowerCase(Locale.ROOT)
                .replaceAll("[.!,:;]+$", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isEmpty()
                || QUESTION_OR_ADVISORY_PATTERN.matcher(normalized).find()
                || TRAILING_QUESTION_WORD.matcher(normalized).matches()) {
            return null;
        }

        String coreCommand = stripPoliteWrappers(normalized);
        if (PUMP_ON_EXPLICIT.matcher(coreCommand).matches()) {
            return new VoiceRpcCommand(METHOD_PUMP, true, "Bật máy bơm");
        }
        if (PUMP_OFF_EXPLICIT.matcher(coreCommand).matches()) {
            return new VoiceRpcCommand(METHOD_PUMP, false, "Tắt máy bơm");
        }
        if (LIGHT_ON_EXPLICIT.matcher(coreCommand).matches()) {
            return new VoiceRpcCommand(METHOD_LIGHT, true, "Bật đèn");
        }
        if (LIGHT_OFF_EXPLICIT.matcher(coreCommand).matches()) {
            return new VoiceRpcCommand(METHOD_LIGHT, false, "Tắt đèn");
        }

        // Với cụm không nhắc tới "máy bơm" như "tưới nước" / "ngừng tưới", chỉ nhận khi là khẩu lệnh trực tiếp
        if (DIRECT_IRRIGATE_ON.matcher(coreCommand).matches()) {
            return new VoiceRpcCommand(METHOD_PUMP, true, "Bật máy bơm");
        }
        if (DIRECT_IRRIGATE_OFF.matcher(coreCommand).matches()) {
            return new VoiceRpcCommand(METHOD_PUMP, false, "Tắt máy bơm");
        }

        return null;
    }

    private static String stripPoliteWrappers(String text) {
        String current = text;
        String previous;
        do {
            previous = current;
            current = LEADING_POLITE.matcher(current).replaceFirst("").trim();
            current = TRAILING_POLITE.matcher(current).replaceFirst("").trim();
        } while (!current.equals(previous));
        return current;
    }
}
