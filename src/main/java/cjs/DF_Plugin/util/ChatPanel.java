package cjs.DF_Plugin.util;

/**
 * 채팅 패널의 "===== [제목] =====" 머리줄과 "==========" 꼬리줄 길이를 맞춥니다.
 * 마인크래프트 기본 글꼴의 글자 폭(픽셀)으로 계산해, 꼬리줄이 머리줄과 같은 길이가 되게 합니다.
 */
public final class ChatPanel {

    /** 머리줄 전체 목표 폭 (픽셀) */
    private static final int TARGET_WIDTH = 228;
    private static final int EQUALS_WIDTH = 6;

    private ChatPanel() {}

    public static String header(String color, String title) {
        int side = sideCount(title);
        String bar = "=".repeat(side);
        return color + bar + " §f[" + title + "] " + color + bar;
    }

    public static String footer(String color, String title) {
        int side = sideCount(title);
        int headerWidth = side * 2 * EQUALS_WIDTH + width(" [" + title + "] ");
        return color + "=".repeat(Math.max(1, Math.round(headerWidth / (float) EQUALS_WIDTH)));
    }

    private static int sideCount(String title) {
        int titleWidth = width(" [" + title + "] ");
        return Math.max(3, Math.round((TARGET_WIDTH - titleWidth) / 2f / EQUALS_WIDTH));
    }

    /** 마인크래프트 기본 글꼴 기준 글자 폭 (글자 사이 1픽셀 포함) */
    public static int width(String text) {
        int total = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§') { i++; continue; } // 색 코드는 폭 없음
            total += charWidth(c);
        }
        return total;
    }

    private static int charWidth(char c) {
        if (c > 127) return 8; // 한글 등 (실측: 한글 한 글자 8픽셀)
        return switch (c) {
            case 'i', '!', '.', ',', ':', ';', '|', '\'' -> 2;
            case 'l', '`' -> 3;
            case 't', 'I', '[', ']', ' ' -> 4;
            case 'f', 'k', '<', '>', '(', ')', '{', '}', '*', '"' -> 5;
            case '@', '~' -> 7;
            default -> 6;
        };
    }
}
