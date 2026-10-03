"""Builds cases.json: saved-graph fixtures (edit-context shape + dataset rows) for the Java/JS parity test.
Rows come from sample-data/sample_bio_experiments.xlsx (cell text exactly as Excel's DataFormatter would give) plus hand-made edge cases.
Run with a Python that has openpyxl:  python make_cases.py > cases.json     then:  node generate_expected.mjs > expected.json"""
import json, os, sys
from openpyxl import load_workbook

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../../../.."))
wb = load_workbook(os.path.join(ROOT, "sample-data", "sample_bio_experiments.xlsx"))

def sheet_rows(name):
    ws = wb[name]; header = [c.value for c in ws[1]]
    rows = []
    for r in ws.iter_rows(min_row=2, values_only=True):
        rows.append({h: ("" if v is None else (str(int(v)) if isinstance(v, float) and v == int(v) else str(v))) for h, v in zip(header, r)})
    return rows

growth, dose, gene, cells, plate = (sheet_rows(n) for n in ("Growth_Curve", "Dose_Response", "Gene_Expression", "Cell_Counts", "Plate_Reader"))

def ctx(gtype, name, x=None, y=None, group=None, cat=None, val=None, filters=None, style=None, layout="long"):
    return {"graph": {"id": "g1", "name": name, "type": gtype, "dataset_id": "d1", "filters": filters or []},
            "config": {"x_axis": x, "y_axes": y or [], "grouping": group, "category": cat, "value": val, "data_layout": layout, "style_overrides": style or {}},
            "sub_dataset": None}

cases = []
def case(name, context, rows): cases.append({"name": name, "editContext": context, "rows": rows})

case("mean_line growth by condition", ctx("mean_line", "Growth", "Time_h", ["OD600"], "Condition"), growth)
case("line (client-side mean/SD) growth by condition", ctx("line", "Growth", "Time_h", ["OD600"], "Condition"), growth)
case("scatter growth by condition", ctx("scatter", "Growth", "Time_h", ["OD600"], "Condition"), growth)
case("scatter growth no grouping", ctx("scatter", "Growth", "Time_h", ["OD600"]), growth)
case("mean_point growth by condition", ctx("mean_point", "Growth", "Time_h", ["OD600"], "Condition"), growth)
case("column gene by group", ctx("column", "Expr", "Gene", ["Relative_Expression"], "Group"), gene)
case("column no grouping", ctx("column", "Expr", "Gene", ["Relative_Expression"]), gene)
case("bar alias", ctx("bar", "Expr", "Gene", ["Relative_Expression"], "Group"), gene)
case("barh gene", ctx("barh", "Expr", "Gene", ["Relative_Expression"]), gene)
case("column two y series", ctx("column", "Two", "Compound", ["Concentration_uM", "Viability_pct"]), dose)
case("line two y series", ctx("line", "Two", "Replicate", ["Concentration_uM", "Viability_pct"]), dose)
case("box x + group", ctx("box", "Box", "Gene", ["Relative_Expression"], "Group"), gene)
case("box x no group", ctx("box", "Box", "Gene", ["Relative_Expression"]), gene)
case("box no x with group", ctx("box", "Box", None, ["Relative_Expression"], "Gene"), gene)
case("box no x no group", ctx("box", "Box", None, ["Relative_Expression"]), gene)
case("box multi y", ctx("box", "Box", None, ["Concentration_uM", "Viability_pct"]), dose)
case("violin x + group", ctx("violin", "Violin", "Gene", ["Relative_Expression"], "Group"), gene)
case("violin no x with group", ctx("violin", "Violin", None, ["Relative_Expression"], "Group"), gene)
case("violin no x no group", ctx("violin", "Violin", None, ["Relative_Expression"]), gene)
case("violin multi y", ctx("violin", "Violin", None, ["Concentration_uM", "Viability_pct"]), dose)
case("pie cells", ctx("pie", "Immune", cat="Cell_Type", val="Count"), cells)
case("donut cells", ctx("donut", "Immune", cat="Cell_Type", val="Count"), cells)
case("heatmap plate", ctx("heatmap", "Plate", "Column", ["Row"], val="Absorbance"), plate)
case("well plate", ctx("well_plate", "Plate", "Column", ["Row"], val="Absorbance"), plate)
case("doseresponse by compound", ctx("doseresponse", "Dose", "Concentration_uM", ["Viability_pct"], "Compound"), dose)
case("filter keeps Treated only", ctx("column", "Treated", "Gene", ["Relative_Expression"], filters=[{"column": "Group", "operator": "IN", "selectedValues": ["Treated"]}]), gene)
case("filter removes everything -> null", ctx("column", "None", "Gene", ["Relative_Expression"], filters=[{"column": "Group", "selectedValues": ["Nope"]}]), gene)
case("two filters", ctx("scatter", "F2", "Time_h", ["OD600"], "Condition", filters=[{"column": "Condition", "selectedValues": ["Drug A", "Control"]}, {"column": "Replicate", "selectedValues": ["1", "2"]}]), growth)
style = {"title": "My title", "xLabel": "Hours", "yLabel": "Optical density", "titleFontSize": 18, "titleFontWeight": "normal", "axisFontSize": 11,
         "bgColor": "#ffffff", "gridColor": "#cccccc", "showGrid": False, "colors": ["#ff0000", "#00ff00", "#0000ff"], "legendPosition": "upper left",
         "textColor": "#111111", "fontFamily": "serif", "fontStyle": "italic", "tickFontSize": 8, "axisFontWeight": "bold"}
case("style overrides applied", ctx("mean_line", "Growth", "Time_h", ["OD600"], "Condition", style=style), growth)
case("pie style default legend none + overrides", ctx("pie", "Immune", cat="Cell_Type", val="Count", style={"title": "Composition", "colors": ["#123456"]}), cells)
case("incomplete: box without y -> null", ctx("box", "Bad", "Gene", [], "Group"), gene)
case("incomplete: pie without value -> null", ctx("pie", "Bad", cat="Cell_Type"), cells)
case("unsupported type -> null", ctx("histogram", "H", "Time_h", ["OD600"]), growth)
# ---- edge cases that exercise JavaScript semantics
messy = [
    {"X": "10", "Y": "1.5", "G": "a"}, {"X": "2", "Y": "2.5", "G": "a"}, {"X": "1", "Y": "3", "G": "a"}, {"X": "2", "Y": "4", "G": "a"},
    {"X": "10", "Y": "", "G": "a"}, {"X": "3", "Y": "none", "G": "a"}, {"X": "4", "Y": "UNKNOWN", "G": "a"}, {"X": "", "Y": "9", "G": "a"},
    {"X": "5", "Y": "undefined", "G": "a"}, {"X": "7", "Y": "0x10", "G": "a"}, {"X": "8", "Y": " 12 ", "G": "a"}, {"X": "9", "Y": "1e2", "G": "a"},
]
case("integer-like x keys ordered numerically; blank/none/unknown rows dropped (line, no group)", ctx("line", "Messy", "X", ["Y"]), messy)
case("same, scatter", ctx("scatter", "Messy", "X", ["Y"]), messy)
labels = [{"X": "Beta", "Y": "2", "G": "u"}, {"X": "Alpha", "Y": "4", "G": "u"}, {"X": "Beta", "Y": "6", "G": "v"}, {"X": "Alpha", "Y": "8", "G": "v"}]
case("line with text x labels and groups", ctx("line", "Labels", "X", ["Y"], "G"), labels)
case("mean_point with text x labels", ctx("mean_point", "Labels", "X", ["Y"], "G"), labels)
typed = [{"X": 1, "Y": 2.5, "G": "a"}, {"X": 2, "Y": 3, "G": "a"}, {"X": 3, "Y": 4.25, "G": "b"}, {"X": 1.5, "Y": 1e-7, "G": "b"}]
case("typed JSON numbers (integral values print without .0)", ctx("column", "Typed", "X", ["Y"], "G"), typed)
case("typed numbers in line", ctx("line", "Typed", "X", ["Y"], "G"), typed)
case("heatmap lexicographic label order (1,10,2)", ctx("heatmap", "Order", "C", ["R"], val="V"),
     [{"C": str(c), "R": r, "V": str(c * 2)} for r in ("A", "B") for c in (1, 2, 10, 3)])
case("well plate with non-numeric value -> 0", ctx("well_plate", "W", "C", ["R"], val="V"),
     [{"C": "1", "R": "A", "V": "x"}, {"C": "2", "R": "A", "V": "3.5"}])
case("column with a non-numeric value -> null point value", ctx("column", "NaN", "G", ["V"]), [{"G": "a", "V": "oops"}, {"G": "b", "V": "2"}])
json.dump(cases, sys.stdout, indent=1)
