package com.example.myapp.data.local.entities;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One growing cycle per authenticated server, owner and station. */
@Entity(tableName = "crop_profiles")
public class CropProfile {
    @PrimaryKey @NonNull public String scope;
    @NonNull public String crop;
    @NonNull public String stage;
    @NonNull public String planted;
    public long lastAttempt;
    public long sampleTime;
    public long validUntil;
    // null = no assessment, empty = assessed without a warning.
    public String review;

    public CropProfile(@NonNull String scope, @NonNull String crop, @NonNull String stage,
                       @NonNull String planted) {
        this.scope = scope;
        this.crop = crop;
        this.stage = stage;
        this.planted = planted;
    }

    public String label() {
        return stage.isEmpty() ? crop : crop + " · " + stage;
    }

    public String context() {
        return label() + (planted.isEmpty() ? "" : " · Ngày gieo/trồng " + planted);
    }

    public static boolean validLabel(String text) {
        return text.matches("(?=.*\\p{L})[\\p{L}0-9][\\p{L}\\p{M}0-9 .()/-]{0,47}");
    }

    // Accept declarations and short answers, never mine a suggestion or a question for a crop.
    private static final String STAGES = "cây con|mạ|nảy mầm|gieo hạt|mới gieo|hồi xanh|đẻ nhánh|"
            + "làm đòng|trổ bông|trổ|chín sữa|chín|sinh trưởng|phát triển thân lá|ra hoa|"
            + "đậu quả|đậu trái|nuôi quả|nuôi trái|thu hoạch|sau thu hoạch|kiến thiết cơ bản";
    private static final String CROPS = "lúa|lúa nước|ngô|bắp|khoai lang|khoai tây|cà chua|ớt|cà phê|"
            + "sầu riêng|hồ tiêu|tiêu|dưa chuột|dưa leo|dưa hấu|dưa lưới|dâu tây|thanh long|xoài|"
            + "chanh|cam|bưởi|chuối|bơ|mít|nhãn|vải|rau muống|rau cải|cải xanh|xà lách|bắp cải|"
            + "đậu xanh|đậu nành|lạc|đậu phộng|mía|sắn|dừa|cao su|hoa hồng|nho|hành lá|cà rốt";
    private static final Pattern DECLARATION = Pattern.compile(
            "(?:(?:(?:tôi|mình|em|tui|nhà tôi) )?(?:đang |mới )?(?:trồng|gieo|cấy) |"
            + "(?:cây trồng|loại cây)\\s*[:=]\\s*)?(?:cây )?(" + CROPS + ")"
            + "(?:[, ]+(?:đang )?(?:ở )?(?:giai đoạn[: ]+)?(" + STAGES + "))?[.!]?");
    private static final Pattern STAGE = Pattern.compile(
            "(?:(?:cây )?đang (?:ở )?)?(?:giai đoạn[: ]+)?(" + STAGES + ")[.!]?");

    public CropProfile learn(String message) {
        String text = message.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        // The app's suggested prompt appends a request after the declaration.
        if (text.startsWith("tôi đang trồng ") || text.startsWith("tôi trồng ")) {
            text = text.split(", (?:cần tư vấn|xin hỏi|cho tôi hỏi|hãy |tư vấn )", 2)[0];
        }
        Matcher declaration = DECLARATION.matcher(text);
        if (declaration.matches()) {
            String name = declaration.group(1);
            boolean same = name.equalsIgnoreCase(crop);
            String next = declaration.group(2);
            if (same && (next == null || next.equalsIgnoreCase(stage))) return this;
            return new CropProfile(scope, title(name), next == null ? "" : title(next), same ? planted : "");
        }
        Matcher change = STAGE.matcher(text);
        if (!crop.isEmpty() && change.matches() && !change.group(1).equalsIgnoreCase(stage)) {
            return new CropProfile(scope, crop, title(change.group(1)), planted);
        }
        return this;
    }

    private static String title(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
