package com.scisketch.render.mcp;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Parses and sanitises CSV text that arrived from a model, before it becomes a dataset. Strict on purpose:
 * bounded size, a real header row, unique column names, no control characters, and spreadsheet-formula cells
 * neutralised (a cell starting with {@code = + @}, or {@code -} when it is not a number, is prefixed with an apostrophe,
 * the standard defence against CSV/Excel formula injection when the data is later exported and opened in a spreadsheet).
 */
final class CsvData {
    static final int MAX_COLUMNS = 50;
    static final int MAX_ROWS = 5000;
    static final int MAX_CELL_CHARS = 500;
    static final int MAX_HEADER_CHARS = 100;

    final List<String> columns;
    final List<List<String>> rows;
    final int neutralizedCells;

    private CsvData(List<String> columns, List<List<String>> rows, int neutralizedCells) {
        this.columns = columns;
        this.rows = rows;
        this.neutralizedCells = neutralizedCells;
    }

    static CsvData parse(String raw) {
        String text = raw.startsWith("﻿") ? raw.substring(1) : raw;
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        if (text.isBlank()) throw new McpToolException("The CSV is empty.");

        char delimiter = detectDelimiter(text);
        List<List<String>> records = readRecords(text, delimiter);
        records.removeIf(r -> r.stream().allMatch(String::isEmpty));
        if (records.size() < 2) throw new McpToolException("The CSV needs a header row and at least one data row.");
        if (records.size() - 1 > MAX_ROWS) throw new McpToolException("Too many rows: at most " + MAX_ROWS + " data rows.");

        List<String> header = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String h : records.get(0)) {
            String name = h.trim();
            if (name.isEmpty()) throw new McpToolException("Every column needs a name in the header row.");
            if (name.length() > MAX_HEADER_CHARS) throw new McpToolException("Column names must be at most " + MAX_HEADER_CHARS + " characters.");
            if (!seen.add(name)) throw new McpToolException("Duplicate column name: '" + name + "'. Column names must be unique.");
            header.add(name);
        }
        if (header.size() > MAX_COLUMNS) throw new McpToolException("Too many columns: at most " + MAX_COLUMNS + ".");

        int neutralized = 0;
        List<List<String>> body = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            List<String> r = records.get(i);
            if (r.size() > header.size()) {
                throw new McpToolException("Row " + i + " has " + r.size() + " values but the header has " + header.size() + " columns.");
            }
            List<String> cells = new ArrayList<>(header.size());
            for (int c = 0; c < header.size(); c++) {
                String cell = c < r.size() ? r.get(c) : "";
                if (cell.length() > MAX_CELL_CHARS) throw new McpToolException("A cell in row " + i + " is longer than " + MAX_CELL_CHARS + " characters.");
                for (int k = 0; k < cell.length(); k++) {
                    char ch = cell.charAt(k);
                    if (ch < 0x20 && ch != '\t' && ch != '\n') throw new McpToolException("Row " + i + " contains a control character.");
                }
                if (isFormula(cell)) {
                    cell = "'" + cell;
                    neutralized++;
                }
                cells.add(cell);
            }
            body.add(cells);
        }
        return new CsvData(header, body, neutralized);
    }

    /** The sanitised data as plain RFC-4180 CSV (comma-separated), ready to hand to the normal upload path. */
    String toCsv() {
        StringBuilder sb = new StringBuilder();
        appendRow(sb, columns);
        for (List<String> r : rows) appendRow(sb, r);
        return sb.toString();
    }

    // ---- internals ----------------------------------------------------------------------------

    static boolean isFormula(String cell) {
        if (cell.isEmpty()) return false;
        char c = cell.charAt(0);
        if (c == '=' || c == '+' || c == '@' || c == '\t') return true;
        if (c == '-') return !isNumber(cell);
        return false;
    }

    private static boolean isNumber(String s) {
        try {
            Double.parseDouble(s.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static char detectDelimiter(String text) {
        String firstLine = text.lines().filter(l -> !l.isBlank()).findFirst().orElse("");
        int commas = 0, semis = 0, tabs = 0;
        boolean quoted = false;
        for (char ch : firstLine.toCharArray()) {
            if (ch == '"') quoted = !quoted;
            else if (!quoted) {
                if (ch == ',') commas++;
                else if (ch == ';') semis++;
                else if (ch == '\t') tabs++;
            }
        }
        if (tabs > commas && tabs >= semis) return '\t';
        if (semis > commas) return ';';
        return ',';
    }

    private static List<List<String>> readRecords(String text, char delimiter) {
        List<List<String>> records = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
            } else if (ch == '"' && cell.length() == 0) {
                quoted = true;
            } else if (ch == delimiter) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                records.add(row);
                row = new ArrayList<>();
                if (records.size() > MAX_ROWS + 2) throw new McpToolException("Too many rows: at most " + MAX_ROWS + " data rows.");
            } else {
                cell.append(ch);
            }
            if (row.size() > MAX_COLUMNS + 50) throw new McpToolException("Too many columns: at most " + MAX_COLUMNS + ".");
        }
        if (quoted) throw new McpToolException("The CSV has an unterminated quoted value.");
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            records.add(row);
        }
        return records;
    }

    private static void appendRow(StringBuilder sb, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) sb.append(',');
            String c = cells.get(i);
            if (c.indexOf(',') >= 0 || c.indexOf('"') >= 0 || c.indexOf('\n') >= 0 || c.indexOf('\t') >= 0 || c.startsWith(" ") || c.endsWith(" ")) {
                sb.append('"').append(c.replace("\"", "\"\"")).append('"');
            } else {
                sb.append(c);
            }
        }
        sb.append('\n');
    }
}
