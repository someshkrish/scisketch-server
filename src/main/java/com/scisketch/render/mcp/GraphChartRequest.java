package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns a saved graph (its config, style overrides, filters and the dataset's rows) into the chart request the chart
 * endpoint takes, so MCP can draw a graph without the browser.
 *
 * <p>This is a deliberate, line-for-line PORT of {@code scisketch-client/src/features/graph/utils/graphChartRequest.js}
 * ({@code buildChartRequestForGraph} and the helpers it uses), limited to the chart types the graph creator offers.
 * Its behaviour is pinned to the JavaScript original by a parity test that runs the real JS over shared fixtures and
 * requires identical output ({@code GraphChartRequestParityTest}). If the JS changes, regenerate the fixtures and fix
 * this class until that test passes again. JavaScript quirks that matter for parity are reproduced on purpose:
 * {@code Number(...)} string parsing, {@code String(...)} formatting, object key ordering of integer-like keys,
 * default {@code Array.sort()} string ordering, and {@code ??} defaults.</p>
 */
final class GraphChartRequest {
    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    /** A chart request: the slug the render service takes (e.g. "bar") plus its body. */
    record Result(String chartType, ObjectNode body) {
    }

    /** The persisted graph config, as {@code mapGraphFromEditContext} shapes it. */
    record Config(String xAxis, String yAxis, String grouping, String category, String value, String dataLayout, List<String> yAxes) {
    }

    /** The chart types this port supports -- exactly the ones the graph creator offers. */
    static final Set<String> SUPPORTED = Set.of("column", "bar", "barh", "line", "mean_line", "mean_point", "scatter", "box",
            "violin", "pie", "donut", "heatmap", "well_plate", "doseresponse");

    private GraphChartRequest() {
    }

    /** {@code canRebuildGraph}: is every config field this chart type needs filled in? */
    static boolean canRebuild(String type, Config c) {
        List<String> required = switch (type) {
            case "bar", "column", "barh", "line", "mean_line", "mean_point", "scatter" -> List.of("xAxis", "yAxes");
            case "box", "violin" -> List.of("yAxes");
            case "pie", "donut" -> List.of("category", "value");
            case "heatmap", "well_plate", "doseresponse" -> List.of("xAxis", "yAxis");
            default -> null;
        };
        if (required == null) return false;
        for (String key : required) {
            boolean ok = switch (key) {
                case "xAxis" -> has(c.xAxis());
                case "yAxis" -> has(c.yAxis());
                case "yAxes" -> c.yAxes() != null && !c.yAxes().isEmpty();
                case "category" -> has(c.category());
                case "value" -> has(c.value());
                default -> false;
            };
            if (!ok) return false;
        }
        return true;
    }

    /**
     * {@code buildChartRequestForGraph}. {@code rows} are the dataset rows (values String / Double / Boolean / null).
     * Returns null when no request can be built (unsupported/incomplete graph, or no rows left after filtering).
     */
    static Result build(String graphType, String graphName, Config config, JsonNode styleOverrides, JsonNode filters,
            List<Map<String, Object>> rows) {
        if (!SUPPORTED.contains(graphType) || !canRebuild(graphType, config)) return null;
        List<Map<String, Object>> data = applyDataFilters(rows, filters);
        if (data.isEmpty()) return null;

        JsonNode o = styleOverrides == null ? F.objectNode() : styleOverrides;
        String chartTitle = orElse(textOrNull(o, "title"), orElse(graphName, "Chart"));
        String xLabel = orElse(textOrNull(o, "xLabel"), orElse(config.xAxis(), "X"));
        String yLabel = orElse(textOrNull(o, "yLabel"), orElse(config.yAxis(), "Y"));

        Config cfg = config;
        if (graphType.equals("pie") || graphType.equals("donut")) {
            cfg = new Config("", "", "", config.category(), config.value(), config.dataLayout(), List.of());
        }
        Payload payload = buildGraphPayload(graphType, data, cfg, chartTitle, xLabel, yLabel, styleFromOverrides(o, graphType));
        if (payload == null) return null;
        return new Result(payload.chartType, payload.body);
    }

    // ---- styleFromOverrides -----------------------------------------------------------------

    static ObjectNode styleFromOverrides(JsonNode o, String graphType) {
        ObjectNode s = F.objectNode();
        s.set("title_fontsize", orNode(o, "titleFontSize", F.numberNode(14)));
        s.set("title_fontweight", orNode(o, "titleFontWeight", F.textNode("bold")));
        s.set("axis_fontsize", orNode(o, "axisFontSize", F.numberNode(12)));
        s.set("axis_fontweight", orNode(o, "axisFontWeight", F.textNode("normal")));
        s.set("tick_fontsize", orNode(o, "tickFontSize", F.numberNode(10)));
        s.set("bg_color", orNode(o, "bgColor", F.textNode("transparent")));
        s.set("grid_color", orNode(o, "gridColor", F.textNode("#dddddd")));
        s.set("show_grid", orNode(o, "showGrid", F.booleanNode(true)));
        s.set("colors", orNode(o, "colors", F.arrayNode()));
        s.set("legendPosition", orNode(o, "legendPosition", F.textNode(graphType.equals("pie") || graphType.equals("donut") ? "none" : "best")));
        s.set("text_color", orNode(o, "textColor", F.textNode("#222222")));
        s.set("font_family", orNode(o, "fontFamily", F.textNode("sans-serif")));
        s.set("font_style", orNode(o, "fontStyle", F.textNode("normal")));
        return s;
    }

    // ---- applyDataFilters ----------------------------------------------------------------------

    static List<Map<String, Object>> applyDataFilters(List<Map<String, Object>> data, JsonNode filters) {
        if (filters == null || !filters.isArray() || filters.isEmpty()) return data;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : data) {
            boolean keep = true;
            for (JsonNode f : filters) {
                String column = textOrNull(f, "column");
                JsonNode selected = f.get("selectedValues");
                if (column == null || column.isEmpty() || selected == null || !selected.isArray() || selected.isEmpty()) continue;
                String value = jsString(row.get(column), row.containsKey(column));
                boolean in = false;
                for (JsonNode sv : selected) {
                    if (sv.isTextual() && sv.asText().equals(value)) in = true;
                }
                if (!in) {
                    keep = false;
                    break;
                }
            }
            if (keep) out.add(row);
        }
        return out;
    }

    // ---- sanitizeGraphData ------------------------------------------------------------------------

    static List<Map<String, Object>> sanitizeGraphData(List<Map<String, Object>> data, Config config) {
        if (data == null || data.isEmpty()) return List.of();
        Set<String> datasetColumns = data.get(0).keySet();
        // Object.keys(config) order: xAxis, yAxis, grouping, category, value, dataLayout, yAxes (insertion order of mapGraphFromEditContext)
        Set<String> active = new LinkedHashSet<>();
        for (String v : new String[] {config.xAxis(), config.yAxis(), config.grouping(), config.category(), config.value(), config.dataLayout()}) {
            if (v != null && !v.trim().isEmpty() && datasetColumns.contains(v)) active.add(v);
        }
        if (config.yAxes() != null) {
            for (String v : config.yAxes()) {
                if (v != null && !v.trim().isEmpty() && datasetColumns.contains(v)) active.add(v);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : data) {
            if (row == null || row.isEmpty()) continue;
            boolean valid = true;
            for (String col : active) {
                if (!row.containsKey(col)) {
                    valid = false;
                    break;
                }
                Object val = row.get(col);
                String s = val == null ? null : jsString(val, true);
                if (val == null || s.trim().isEmpty() || s.equalsIgnoreCase("undefined") || s.equalsIgnoreCase("none") || s.equalsIgnoreCase("unknown")) {
                    valid = false;
                    break;
                }
            }
            if (valid) out.add(row);
        }
        return out;
    }

    // ---- aggregateMeanMedian ------------------------------------------------------------------------

    static List<Map<String, Object>> aggregateMeanMedian(List<Map<String, Object>> data, String xCol, List<String> yCols, String groupCol) {
        if (data == null || data.isEmpty()) return List.of();
        if (xCol == null || xCol.isEmpty()) return data;
        if (yCols == null || yCols.isEmpty()) return data;
        boolean grouped = groupCol != null && !groupCol.isEmpty();

        Map<String, Group> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : data) {
            Object xv = row.get(xCol);
            String xVal = xv != null ? jsString(xv, true) : "Unknown";
            Object gv = grouped ? row.get(groupCol) : null;
            String groupVal = grouped && gv != null ? jsString(gv, true) : "";
            String key = grouped ? xVal + "||" + groupVal : xVal;
            Group g = groups.computeIfAbsent(key, k -> new Group(xVal, groupVal, yCols));
            for (String col : yCols) {
                Object v = row.get(col);
                if (v != null && !"".equals(v)) {
                    double d = jsNumber(v);
                    if (!Double.isNaN(d)) g.yVals.get(col).add(d);
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Group g : jsObjectValues(groups)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(xCol, g.xVal);
            if (grouped) row.put(groupCol, g.groupVal);
            for (String col : yCols) {
                List<Double> vals = g.yVals.get(col);
                if (vals.isEmpty()) {
                    row.put(col, 0.0);
                    row.put(col + "_sd", 0.0);
                } else {
                    double sum = 0;
                    for (double v : vals) sum += v;
                    double mean = sum / vals.size();
                    row.put(col, mean);
                    double sd = 0;
                    if (vals.size() > 1) {
                        double ss = 0;
                        for (double v : vals) ss += Math.pow(v - mean, 2);
                        sd = Math.sqrt(ss / (vals.size() - 1));
                    }
                    row.put(col + "_sd", sd);
                }
            }
            out.add(row);
        }
        return out;
    }

    private static final class Group {
        final String xVal;
        final String groupVal;
        final Map<String, List<Double>> yVals = new LinkedHashMap<>();

        Group(String xVal, String groupVal, List<String> yCols) {
            this.xVal = xVal;
            this.groupVal = groupVal;
            for (String c : yCols) yVals.put(c, new ArrayList<>());
        }
    }

    // ---- buildGraphPayload ---------------------------------------------------------------------------

    private record Payload(String chartType, ObjectNode body) {
    }

    private interface PointMapper {
        ObjectNode map(Map<String, Object> d, String yCol);
    }

    private static Payload buildGraphPayload(String graphType, List<Map<String, Object>> data, Config config, String chartTitle,
            String xLabel, String yLabel, ObjectNode style) {
        List<Map<String, Object>> sanitized = sanitizeGraphData(data, config);
        String x = config.xAxis();
        List<String> yAxes = config.yAxes() != null && !config.yAxes().isEmpty() ? config.yAxes()
                : has(config.yAxis()) ? List.of(config.yAxis()) : List.of();
        String y = yAxes.isEmpty() ? "" : yAxes.get(0);
        String groupCol = config.grouping();
        String category = config.category();
        String value = config.value();

        List<Map<String, Object>> processed = sanitized;
        if (graphType.equals("mean_point") || graphType.equals("line")) {
            processed = aggregateMeanMedian(sanitized, x, yAxes, groupCol);
        }

        // Shared by the series-style charts (the JS buildSeriesPayload closure).
        PointMapper mapper = null;
        String slug = null;
        switch (graphType) {
            case "bar", "column" -> {
                slug = "bar";
                mapper = (d, yCol) -> obj("label", F.textNode(jsString(d.get(x), d.containsKey(x))), "value", num(jsNumber(d.get(yCol))));
            }
            case "barh" -> {
                slug = "barh";
                mapper = (d, yCol) -> obj("label", F.textNode(jsString(d.get(x), d.containsKey(x))), "value", num(jsNumber(d.get(yCol))));
            }
            case "line", "mean_line" -> {
                slug = "line";
                mapper = (d, yCol) -> {
                    double xn = jsNumber(d.get(x));
                    ObjectNode p = F.objectNode();
                    p.set("x", Double.isNaN(xn) ? F.textNode(jsString(d.get(x), d.containsKey(x))) : num(xn));
                    p.set("y", num(jsNumber(d.get(yCol))));
                    addYerr(p, d, yCol);
                    return p;
                };
            }
            case "scatter" -> {
                slug = "scatter";
                mapper = (d, yCol) -> obj("x", num(jsNumber(d.get(x))), "y", num(jsNumber(d.get(yCol))));
            }
            case "mean_point" -> {
                slug = "scatter";
                mapper = (d, yCol) -> {
                    ObjectNode p = F.objectNode();
                    p.set("x", F.textNode(jsString(d.get(x), d.containsKey(x))));
                    p.set("y", num(jsNumber(d.get(yCol))));
                    addYerr(p, d, yCol);
                    return p;
                };
            }
            default -> { /* handled below */ }
        }
        if (mapper != null) {
            return buildSeriesPayload(slug, mapper, processed, yAxes, y, x, groupCol, chartTitle, xLabel, yLabel, style, graphType);
        }

        switch (graphType) {
            case "box", "violin" -> {
                return boxOrViolin(graphType, sanitized, yAxes, y, x, groupCol, chartTitle, xLabel, yLabel, style);
            }
            case "pie", "donut" -> {
                ArrayNode pie = F.arrayNode();
                for (Map<String, Object> d : sanitized) {
                    pie.add(obj("label", F.textNode(jsString(d.get(category), d.containsKey(category))), "value", num(jsNumber(d.get(value)))));
                }
                ObjectNode body = F.objectNode();
                body.set("data", pie);
                body.put("title", chartTitle);
                body.set("style", style);
                body.put("graphType", graphType);
                return new Payload("pie", body);
            }
            case "heatmap" -> {
                return heatmap(sanitized, config, chartTitle, style);
            }
            case "well_plate" -> {
                return wellPlate(sanitized, config, chartTitle, xLabel, yLabel, style);
            }
            case "doseresponse" -> {
                ObjectNode body = F.objectNode();
                body.set("data", rowsToJson(sanitized));
                body.put("title", chartTitle);
                body.set("x_col", textOrNullNode(config.xAxis()));
                body.set("y_col", textOrNullNode(config.yAxis()));
                body.set("group_col", textOrNullNode(config.grouping()));
                body.set("style", style);
                return new Payload("doseresponse", body);
            }
            default -> {
                return null;
            }
        }
    }

    private static Payload buildSeriesPayload(String slug, PointMapper mapper, List<Map<String, Object>> processed, List<String> yAxes,
            String y, String x, String groupCol, String chartTitle, String xLabel, String yLabel, ObjectNode style, String graphType) {
        if (yAxes.isEmpty()) return null;
        ObjectNode body = F.objectNode();
        if (yAxes.size() > 1) {
            ArrayNode series = F.arrayNode();
            for (String yName : yAxes) {
                ArrayNode points = F.arrayNode();
                for (Map<String, Object> d : processed) points.add(mapper.map(d, yName));
                series.add(obj("name", F.textNode(yName), "points", points));
            }
            body.set("data", series);
            body.put("title", chartTitle);
            body.put("x_label", orElse(xLabel, x));
            body.put("y_label", orElse(yLabel, String.join(", ", yAxes)));
        } else if (has(groupCol) && !processed.isEmpty() && processed.get(0).containsKey(groupCol)) {
            Set<Object> distinct = new LinkedHashSet<>();
            for (Map<String, Object> d : processed) distinct.add(d.get(groupCol));
            ArrayNode series = F.arrayNode();
            for (Object g : distinct) {
                if (g == null || "".equals(g)) continue;
                ArrayNode points = F.arrayNode();
                for (Map<String, Object> d : processed) {
                    if (Objects.equals(d.get(groupCol), g)) points.add(mapper.map(d, y));
                }
                series.add(obj("name", F.textNode(jsString(g, true)), "points", points));
            }
            body.set("data", series);
            body.put("title", chartTitle);
            body.put("x_label", orElse(xLabel, x));
            body.put("y_label", orElse(yLabel, y));
        } else {
            ArrayNode points = F.arrayNode();
            for (Map<String, Object> d : processed) points.add(mapper.map(d, y));
            body.set("data", points);
            body.put("title", chartTitle);
            body.put("x_label", orElse(xLabel, x));
            body.put("y_label", orElse(yLabel, y));
        }
        body.set("style", style);
        body.put("graphType", graphType);
        return new Payload(slug, body);
    }

    private static Payload boxOrViolin(String type, List<Map<String, Object>> sanitized, List<String> yAxes, String y, String x,
            String groupCol, String chartTitle, String xLabel, String yLabel, ObjectNode style) {
        ObjectNode body = F.objectNode();
        if (yAxes.size() > 1) {
            ArrayNode arr = F.arrayNode();
            for (String yName : yAxes) arr.add(obj("label", F.textNode(yName), "values", numericValues(sanitized, yName, null, null)));
            body.set("data", arr);
            body.put("title", chartTitle);
            body.put("x_label", orElse(xLabel, "Column"));
            body.put("y_label", orElse(yLabel, String.join(", ", yAxes)));
        } else if (has(x)) {
            body.set("data", rowsToJson(sanitized));
            body.put("x_col", x);
            body.put("y_col", y);
            body.set("group_col", has(groupCol) ? F.textNode(groupCol) : F.nullNode());
            body.put("title", chartTitle);
            body.put("x_label", orElse(xLabel, x));
            body.put("y_label", orElse(yLabel, y));
        } else {
            boolean grouped = has(groupCol);
            ArrayNode arr = F.arrayNode();
            if (grouped) {
                Set<Object> groups = new LinkedHashSet<>();
                for (Map<String, Object> d : sanitized) {
                    Object g = d.get(groupCol);
                    if (truthy(g)) groups.add(g);
                }
                for (Object g : groups) arr.add(obj("label", F.textNode(jsString(g, true)), "values", numericValues(sanitized, y, groupCol, g)));
            } else {
                arr.add(obj("label", F.textNode(y), "values", numericValues(sanitized, y, null, null)));
            }
            body.set("data", arr);
            body.put("title", chartTitle);
            body.put("x_label", orElse(xLabel, grouped ? groupCol : "Group"));
            body.put("y_label", orElse(yLabel, y));
        }
        body.set("style", style);
        return new Payload(type, body);
    }

    private static Payload heatmap(List<Map<String, Object>> sanitized, Config config, String chartTitle, ObjectNode style) {
        String hx = config.xAxis();
        String hy = config.yAxis();
        String valCol = has(config.value()) ? config.value() : firstNumericOtherColumn(sanitized, hx, hy);
        List<String> xVals = sortedDistinct(sanitized, hx);
        List<String> yVals = sortedDistinct(sanitized, hy);
        double[][] matrix = new double[yVals.size()][xVals.size()];
        for (Map<String, Object> d : sanitized) {
            int xi = xVals.indexOf(jsString(d.get(hx), d.containsKey(hx)));
            int yi = yVals.indexOf(jsString(d.get(hy), d.containsKey(hy)));
            if (xi != -1 && yi != -1) {
                double n = valCol == null ? Double.NaN : jsNumber(d.get(valCol));
                matrix[yi][xi] = Double.isNaN(n) ? 0 : n;   // Number(x) || 0
            }
        }
        ArrayNode m = F.arrayNode();
        for (double[] row : matrix) {
            ArrayNode r = F.arrayNode();
            for (double v : row) r.add(num(v));
            m.add(r);
        }
        ObjectNode body = F.objectNode();
        body.set("matrix", m);
        body.set("x_labels", stringArray(xVals));
        body.set("y_labels", stringArray(yVals));
        body.put("title", chartTitle);
        body.set("style", style);
        return new Payload("heatmap", body);
    }

    private static Payload wellPlate(List<Map<String, Object>> sanitized, Config config, String chartTitle, String xLabel, String yLabel,
            ObjectNode style) {
        String hx = config.xAxis();
        String hy = config.yAxis();
        String valCol = has(config.value()) ? config.value() : firstNumericOtherColumn(sanitized, hx, hy);
        ArrayNode points = F.arrayNode();
        for (Map<String, Object> d : sanitized) {
            double n = valCol == null ? Double.NaN : jsNumber(d.get(valCol));
            ObjectNode p = F.objectNode();
            p.set("row", valueNode(d.get(hy)));
            p.set("col", valueNode(d.get(hx)));
            p.set("value", num(Double.isNaN(n) ? 0 : n));
            points.add(p);
        }
        ObjectNode body = F.objectNode();
        body.set("data", points);
        body.put("x_label", orElse(xLabel, hx));
        body.put("y_label", orElse(yLabel, hy));
        body.put("title", chartTitle);
        body.set("style", style);
        return new Payload("well_plate", body);
    }

    // ---- JavaScript semantics ----------------------------------------------------------------------------

    private static final Pattern DECIMAL = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$");

    /** JavaScript {@code Number(v)}. */
    static double jsNumber(Object v) {
        if (v == null) return 0;
        if (v instanceof Double d) return d;
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof Boolean b) return b ? 1 : 0;
        String s = v.toString().trim();
        if (s.isEmpty()) return 0;
        if (DECIMAL.matcher(s).matches()) return Double.parseDouble(s);
        switch (s) {
            case "Infinity", "+Infinity" -> { return Double.POSITIVE_INFINITY; }
            case "-Infinity" -> { return Double.NEGATIVE_INFINITY; }
            default -> { /* fall through */ }
        }
        try {
            if (s.length() > 2 && s.charAt(0) == '0') {
                char k = Character.toLowerCase(s.charAt(1));
                if (k == 'x') return Long.parseLong(s.substring(2), 16);
                if (k == 'b') return Long.parseLong(s.substring(2), 2);
                if (k == 'o') return Long.parseLong(s.substring(2), 8);
            }
        } catch (NumberFormatException ignored) {
            // not a number
        }
        return Double.NaN;
    }

    /** JavaScript {@code String(v)}: integral doubles print without ".0"; a missing value prints "undefined". */
    static String jsString(Object v, boolean present) {
        if (!present) return "undefined";
        if (v == null) return "null";
        if (v instanceof Double d) {
            if (d == Math.rint(d) && Math.abs(d) < 1e21) return String.valueOf((long) d.doubleValue());
            return d.toString();
        }
        return v.toString();
    }

    private static String jsString(Object v) {
        return jsString(v, true);
    }

    private static boolean truthy(Object g) {
        return g != null && !"".equals(g) && !(g instanceof Boolean b && !b);
    }

    /** Order of {@code Object.values(obj)}: integer-like keys ascending first, then the rest in insertion order. */
    private static List<Group> jsObjectValues(Map<String, Group> groups) {
        List<Map.Entry<String, Group>> ints = new ArrayList<>();
        List<Group> rest = new ArrayList<>();
        for (Map.Entry<String, Group> e : groups.entrySet()) {
            if (isArrayIndex(e.getKey())) ints.add(e);
            else rest.add(e.getValue());
        }
        ints.sort((a, b) -> Long.compare(Long.parseLong(a.getKey()), Long.parseLong(b.getKey())));
        List<Group> out = new ArrayList<>();
        ints.forEach(e -> out.add(e.getValue()));
        out.addAll(rest);
        return out;
    }

    private static boolean isArrayIndex(String k) {
        if (k.isEmpty() || k.length() > 10) return false;
        if (k.length() > 1 && k.charAt(0) == '0') return false;
        for (int i = 0; i < k.length(); i++) if (!Character.isDigit(k.charAt(i)) || k.charAt(i) > '9') return false;
        return Long.parseLong(k) < 4294967295L;
    }

    // ---- small helpers -------------------------------------------------------------------------------------------

    private static boolean has(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static String orElse(String a, String b) {
        return a != null && !a.isEmpty() ? a : b;
    }

    private static String textOrNull(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static JsonNode textOrNullNode(String s) {
        return s == null ? F.nullNode() : F.textNode(s);
    }

    /** {@code overrides[field] ?? fallback}. */
    private static JsonNode orNode(JsonNode o, String field, JsonNode fallback) {
        JsonNode v = o.get(field);
        return v == null || v.isNull() ? fallback : v;
    }

    private static JsonNode num(double d) {
        return Double.isNaN(d) || Double.isInfinite(d) ? F.nullNode() : F.numberNode(d);
    }

    private static ObjectNode obj(String k1, JsonNode v1, String k2, JsonNode v2) {
        ObjectNode n = F.objectNode();
        n.set(k1, v1);
        n.set(k2, v2);
        return n;
    }

    private static void addYerr(ObjectNode p, Map<String, Object> d, String yCol) {
        String key = yCol + "_sd";
        if (d.containsKey(key)) p.set("yerr", valueNode(d.get(key)));
    }

    private static JsonNode valueNode(Object v) {
        if (v == null) return F.nullNode();
        if (v instanceof Double d) return num(d);
        if (v instanceof Boolean b) return F.booleanNode(b);
        return F.textNode(v.toString());
    }

    private static ArrayNode numericValues(List<Map<String, Object>> rows, String col, String groupCol, Object group) {
        ArrayNode out = F.arrayNode();
        for (Map<String, Object> d : rows) {
            if (groupCol != null && !Objects.equals(d.get(groupCol), group)) continue;
            double n = jsNumber(d.get(col));
            if (!Double.isNaN(n)) out.add(num(n));
        }
        return out;
    }

    private static ArrayNode rowsToJson(Collection<Map<String, Object>> rows) {
        ArrayNode out = F.arrayNode();
        for (Map<String, Object> r : rows) {
            ObjectNode o = F.objectNode();
            r.forEach((k, v) -> o.set(k, valueNode(v)));
            out.add(o);
        }
        return out;
    }

    private static ArrayNode stringArray(List<String> list) {
        ArrayNode a = F.arrayNode();
        list.forEach(a::add);
        return a;
    }

    private static List<String> sortedDistinct(List<Map<String, Object>> rows, String col) {
        Set<String> s = new LinkedHashSet<>();
        for (Map<String, Object> d : rows) s.add(jsString(d.get(col), d.containsKey(col)));
        List<String> list = new ArrayList<>(s);
        list.sort(String::compareTo);   // Array.prototype.sort() default: UTF-16 code-unit order
        return list;
    }

    private static String firstNumericOtherColumn(List<Map<String, Object>> rows, String hx, String hy) {
        if (rows.isEmpty()) return null;
        for (Map.Entry<String, Object> e : rows.get(0).entrySet()) {
            if (!e.getKey().equals(hx) && !e.getKey().equals(hy) && !Double.isNaN(jsNumber(e.getValue()))) return e.getKey();
        }
        return null;
    }
}
