package com.zhikeban.bishe.service;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本切片器（纯函数，无框架依赖）。
 *
 * <p>★ 口径：**段落优先**——先把原文按空行/换行拆成段落，再按字数把段落装进切片；
 * 只有当单个段落本身超过切片上限时才退化为定长窗口（窗口之间保留 {@code overlap} 字符重叠）。
 * 这样"同一主题在同一段"时不会被硬切成两半（对照实验里第 4 题暴露的就是硬切的问题）。
 *
 * <p>★ 这是**启发式**切片，不是语义分句：没有标点模型、没有标题识别。好处是可解释、可单测、
 * 零依赖；代价是遇到"一节内容跨好几个自然段"时仍可能切开。
 */
public final class Chunker {

    private Chunker() {
    }

    /**
     * 把原文切成若干片段。
     *
     * @param raw     原文（允许 {@code \r\n}）
     * @param size    单片目标字数（必须 &gt; 0）
     * @param overlap 定长窗口之间的重叠字数（{@code 0 <= overlap < size}）
     * @return 非空片段（已 strip，去掉空串）；原文为空时返回空列表
     */
    public static List<String> split(String raw, int size, int overlap) {
        if (raw == null) {
            return List.of();
        }
        if (size <= 0) {
            throw new IllegalArgumentException("切片长度必须大于 0：" + size);
        }
        int ov = Math.max(0, Math.min(overlap, size - 1));
        String text = raw.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (text.isEmpty()) {
            return List.of();
        }

        List<String> paragraphs = new ArrayList<>();
        for (String p : text.split("\n+")) {
            String t = p.strip();
            if (!t.isEmpty()) {
                paragraphs.add(t);
            }
        }

        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String p : paragraphs) {
            if (p.length() > size) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                List<String> windows = window(p, size, ov);
                for (int i = 0; i < windows.size() - 1; i++) {
                    out.add(windows.get(i));
                }
                cur.append(windows.get(windows.size() - 1));
                continue;
            }
            if (cur.length() == 0) {
                cur.append(p);
                continue;
            }
            if (cur.length() + 1 + p.length() > size) {
                String prev = cur.toString();
                out.add(prev);
                cur.setLength(0);
                String tail = tail(prev, ov);
                // ★ 只有"尾重叠 + 新段"仍在预算内才带重叠，否则宁可断句也不超预算
                if (!tail.isBlank() && tail.length() + 1 + p.length() <= size) {
                    cur.append(tail).append('\n');
                }
                cur.append(p);
            } else {
                cur.append('\n').append(p);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString().strip());
        }
        return out.stream().filter(s -> !s.isBlank()).toList();
    }

    /** 定长窗口（最后一段可能短于 size）。 */
    private static List<String> window(String paragraph, int size, int overlap) {
        List<String> pieces = new ArrayList<>();
        int step = Math.max(1, size - overlap);
        for (int start = 0; start < paragraph.length(); start += step) {
            int end = Math.min(start + size, paragraph.length());
            pieces.add(paragraph.substring(start, end));
            if (end == paragraph.length()) {
                break;
            }
        }
        return pieces;
    }

    /** 取末尾 {@code n} 个字符作为重叠种子（按词边界不可行时就这样，中文没有空格分词）。 */
    private static String tail(String s, int n) {
        if (n <= 0 || s.isEmpty()) {
            return "";
        }
        return s.length() <= n ? s : s.substring(s.length() - n).stripLeading();
    }
}
