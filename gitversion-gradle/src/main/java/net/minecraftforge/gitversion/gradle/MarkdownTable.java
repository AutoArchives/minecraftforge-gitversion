/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import org.gradle.api.logging.Logger;

import java.util.ArrayList;
import java.util.List;

/// Renders and parses markdown tables with equal-width columns, suitable for monospace terminal display
/// and human-readable data files.
///
/// Rendering example:
///
/// | Project | Version | Tag  | Offset | Published |
/// | ------- | ------- | ---- | ------ | --------- |
/// | root    | 66.1.10 | 66.1 | 10     | inherit   |
/// | core    | 1.0.2   | 1.0  | 2      | yes       |
///
/// Cells must be single-line strings without pipe characters.
final class MarkdownTable {
    private final String[] headers;
    private final List<String[]> rows = new ArrayList<>();

    /// @param headers the column headers, in display order.
    MarkdownTable(String... headers) {
        this.headers = headers;
    }

    /// Adds a single row to the table.
    void addRow(String... cells) {
        rows.add(cells);
    }

    /// Renders the complete markdown table (header, separator, and all rows) with columns
    /// padded to their maximum width.
    String render() {
        int cols = headers.length;
        int[] widths = computeWidths(cols);

        var sb = new StringBuilder();
        appendRow(sb, headers, widths);
        appendSeparator(sb, widths);
        for (var row : rows)
            appendRow(sb, row, widths);
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n')
            sb.setLength(sb.length() - 1);
        return sb.toString();
    }

    /// Prints the table to a Gradle logger with aligned columns (no pipe characters).
    void print(Logger log) {
        int cols = headers.length;
        int[] widths = computeWidths(cols);

        logLifecycle(log, formatPlain(headers, widths));
        logLifecycle(log, formatPlainSeparator(widths));
        for (var row : rows)
            logLifecycle(log, formatPlain(row, widths));
    }

    private int[] computeWidths(int cols) {
        int[] widths = new int[cols];
        for (int i = 0; i < cols; i++)
            widths[i] = safeLength(headers[i]);
        for (var row : rows)
            for (int i = 0; i < Math.min(cols, row.length); i++)
                widths[i] = Math.max(widths[i], safeLength(row[i]));
        return widths;
    }

    // --- markdown rendering ---

    private static void appendRow(StringBuilder sb, String[] cells, int[] widths) {
        sb.append('|');
        for (int i = 0; i < widths.length; i++) {
            String cell = (i < cells.length && cells[i] != null) ? cells[i] : "";
            sb.append(' ').append(pad(escape(cell), widths[i])).append(" |");
        }
        sb.append('\n');
    }

    private static void appendSeparator(StringBuilder sb, int[] widths) {
        sb.append('|');
        for (int w : widths)
            sb.append(" ").append("-".repeat(w)).append(" |");
        sb.append('\n');
    }

    // --- plain-text rendering for terminal ---

    private static String formatPlain(String[] cells, int[] widths) {
        var sb = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            String cell = (i < cells.length && cells[i] != null) ? cells[i] : "";
            sb.append(pad(cell, widths[i]));
            if (i < widths.length - 1)
                sb.append("  ");
        }
        return sb.toString();
    }

    private static String formatPlainSeparator(int[] widths) {
        var sb = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            sb.append("-".repeat(widths[i]));
            if (i < widths.length - 1)
                sb.append("  ");
        }
        return sb.toString();
    }

    // --- parsing ---

    /// Parses a markdown table's content string into its data rows (header and separator are skipped).
    /// Returns an empty list if no data rows are found.
    static List<String[]> parse(String content) {
        var result = new ArrayList<String[]>();
        boolean headerSkipped = false;
        for (var rawLine : content.split("\n")) {
            var line = rawLine.trim();
            if (line.isEmpty())
                continue;
            if (isSeparator(line))
                continue;
            if (!headerSkipped) {
                headerSkipped = true;
                continue;
            }
            result.add(decodeRow(line));
        }
        return result;
    }

    /// Returns {@code true} if the line is a markdown separator row (only pipes, dashes, colons).
    static boolean isSeparator(String line) {
        var s = line.trim().replace(" ", "");
        if (s.isEmpty() || !s.contains("-"))
            return false;
        for (char c : s.toCharArray())
            if (c != '|' && c != '-' && c != ':')
                return false;
        return true;
    }

    /// Decodes a markdown table line into its trimmed, unescaped cells.
    static String[] decodeRow(String line) {
        var trimmed = line.trim();
        if (trimmed.startsWith("|"))
            trimmed = trimmed.substring(1);
        if (trimmed.endsWith("|"))
            trimmed = trimmed.substring(0, trimmed.length() - 1);

        var parts = new ArrayList<String>();
        var cur = new StringBuilder();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\\' && i + 1 < trimmed.length() && trimmed.charAt(i + 1) == '|') {
                cur.append('|');
                i++;
            } else if (c == '|') {
                parts.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString().trim());

        var out = new String[parts.size()];
        for (int i = 0; i < parts.size(); i++)
            out[i] = parts.get(i);
        return out;
    }

    // --- utility ---

    /// Escapes a cell value for inclusion in a markdown table (pipes, newlines).
    static String escape(String s) {
        if (s == null) return "";
        return s.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }

    private static int safeLength(String s) {
        return s == null ? 0 : s.length();
    }

    private static String pad(String s, int width) {
        if (s.length() >= width)
            return s;
        var sb = new StringBuilder(s);
        while (sb.length() < width)
            sb.append(' ');
        return sb.toString();
    }

    private static void logLifecycle(Logger log, String msg) {
        log.lifecycle(msg);
    }
}
