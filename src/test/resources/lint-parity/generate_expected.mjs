// Builds the fixture slides (hand-made scenarios + a seeded random batch) and runs the REAL client implementation over them. The Java rules
// (SlideLint) must produce the same issues -- see LintParityTest. Re-run after any change to either implementation or to lint/rules.json:
//   node generate_expected.mjs
// writes fixtures.json (inputs, shared with the Java test) and expected.json (what the client produces).
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const here = path.dirname(fileURLToPath(import.meta.url));
const { lintSlide } = await import(path.resolve(here, '../../../../../scisketch-client/src/features/sketch/lint/slideLint.js'));
const config = JSON.parse(readFileSync(path.resolve(here, '../../../main/resources/lint/rules.json'), 'utf8'));

// ---- a tiny slide builder ------------------------------------------------------------------------------
class Slide {
  constructor(w = 960, h = 672) {
    this.w = w; this.h = h; this.z = 0;
    this.nodes = { root: { id: 'root', type: 'root', parent: null, children: [], transform: { x: 0, y: 0 }, properties: {}, metadata: {} } };
    this.measured = [];
  }
  _def(id, type, parent, props = {}, transform = { x: 0, y: 0 }) {
    this.nodes[id] = { id, type, parent, children: [], transform, properties: props, metadata: {} };
    if (parent === 'root') this.nodes.root.children.push(id);
    return this.nodes[id];
  }
  _m(id, type, rect, extra = {}) {
    const m = { id, type, z: this.z++, visible: true, opacity: 1, rect, texts: [], ...extra };
    this.measured.push(m);
    this.last = m;
    return this;
  }
  obj(id, type, x, y, w, h, props = {}, parent = 'root', extra = {}) {
    this._def(id, type, parent, props);
    return this._m(id, type, { x, y, width: w, height: h }, extra);
  }
  shape(id, x, y, w, h, fill, type = 'rect', parent = 'root', extra = {}) { return this.obj(id, type, x, y, w, h, { fill }, parent, extra); }
  text(id, content, x, y, w, h, fontSize, fill, lines, maxLine, bgLum, o = {}) {
    const m = this.obj(id, 'text', x, y, w, h, { text: content, fontSize }).last;
    m.texts.push({
      text: content, fontSize, fontFamily: o.family ?? 'Roboto', fontStyle: o.style ?? 'normal', align: o.align ?? 'left', fill, lines, maxLineWidth: maxLine,
      rect: { x, y, width: w, height: h }, background: o.noBg ? null : { hex: '#000000', luminance: bgLum, spread: o.spread ?? 0.02 },
    });
    return this;
  }
  arrow(id, x1, y1, x2, y2, props = {}, type = 'arrow') {
    this._def(id, type, 'root', { points: [0, 0, x2 - x1, y2 - y1], ...props }, { x: x2, y: y2 });
    return this._m(id, type, { x: Math.min(x1, x2), y: Math.min(y1, y2), width: Math.abs(x2 - x1), height: Math.abs(y2 - y1) + 1 });
  }
  build(options = {}) {
    return {
      layer: { sceneGraph: { root: 'root', nodes: this.nodes } },
      measured: { canvas: { width: this.w, height: this.h }, nodes: this.measured },
      options,
    };
  }
}

// ---- hand-made scenarios (the ones SlideLintTest names, so a failure points at a rule) -------------------
const scenarios = [];
const scenario = (name, slide, options = {}) => scenarios.push({ name, ...slide.build(options) });

scenario('clean', new Slide().shape('card', 100, 200, 300, 160, '#CFE8DC').text('title', 'Results at a glance', 100, 60, 700, 50, 40, '#111827', 1, 420, 1.0)
  .text('body', 'Growth doubled in treated cells', 120, 220, 260, 60, 20, '#111827', 2, 240, 0.74).shape('card2', 560, 200, 300, 160, '#CFE8DC').arrow('arrow', 400, 280, 560, 280));
scenario('out-of-bounds', new Slide().text('t', 'Cut off title text', -40, 60, 400, 40, 28, '#111827', 1, 300, 1.0).shape('parked', -3000, 20, 100, 50, '#FF0000')
  .shape('toobig', -10, -10, 1200, 300, '#CCDDEE'));
scenario('full-bleed-near-edge', new Slide().shape('bg', -2, -2, 964, 676, '#102030').text('t', 'Hugging the left edge', 4, 100, 300, 30, 20, '#FFFFFF', 1, 200, 0.01));
scenario('near-edge-ignored', new Slide().text('t', 'Hugging the left edge', 4, 100, 300, 30, 20, '#FFFFFF', 1, 200, 0.01), { ignore: ['near-edge'], marginPercent: 3 });
scenario('text-overlap', new Slide().text('a', 'First heading line', 100, 100, 400, 40, 28, '#111827', 1, 300, 1.0).text('b', 'Second heading line', 120, 115, 400, 40, 28, '#111827', 1, 320, 1.0));
scenario('text-covered', new Slide().text('t', 'Hidden label', 100, 100, 200, 30, 20, '#111827', 1, 120, 1.0).shape('cover', 80, 90, 260, 60, '#224466'));
scenario('text-on-card-ok', new Slide().shape('card', 80, 90, 260, 60, '#224466').text('t', 'On top label', 100, 100, 200, 30, 20, '#FFFFFF', 1, 120, 0.05));
scenario('overflow-vertical', new Slide().shape('card', 100, 100, 200, 80, '#E8F1F2').text('t', 'Body copy that wraps onto many lines and falls out of the card', 110, 110, 180, 120, 18, '#111827', 6, 170, 0.85));
scenario('overflow-sideways', new Slide().shape('card', 100, 100, 200, 80, '#E8F1F2').text('t', 'A single long line of text that is wider than its card', 110, 120, 400, 24, 18, '#111827', 1, 380, 0.85));
scenario('overflow-both', new Slide().shape('card', 100, 100, 200, 80, '#E8F1F2').text('t', 'Long text wrapping wide and falling out of the card at the bottom', 110, 110, 380, 120, 18, '#111827', 4, 370, 0.85));
scenario('overflow-centered', new Slide().shape('card', 100, 100, 200, 80, '#E8F1F2').text('t', 'Centered long text that leaves the card', 90, 120, 400, 24, 18, '#111827', 1, 360, 0.85, { align: 'center' }));
scenario('contrast', new Slide().text('a', 'Pale grey on white', 100, 100, 300, 30, 20, '#CCCCCC', 1, 200, 1.0).text('b', 'Dark text on navy', 100, 200, 300, 30, 20, '#334155', 1, 200, 0.02)
  .text('c', 'Mid grey', 100, 300, 300, 30, 20, '#767676', 1, 200, 1.0).text('d', 'Grey', 100, 400, 300, 30, 14, '#949494', 1, 100, 1.0).text('e', 'Large grey', 100, 450, 300, 40, 28, '#949494', 1, 100, 1.0)
  .text('f', 'Bold large', 100, 520, 300, 40, 19, '#9a9a9a', 1, 100, 1.0, { style: 'bold' }).text('g', 'Busy bg', 100, 580, 300, 30, 20, '#555555', 1, 100, 0.6, { spread: 0.7 })
  .text('h', 'No bg sample', 500, 100, 200, 30, 20, '#EEEEEE', 1, 100, 1.0, { noBg: true }));
scenario('contrast-suggestions', (() => {
  const s = new Slide();
  const cases = [['#B45309', 0.01], ['#FFFFFF', 0.21], ['#FF0000', 0.18], ['#334155', 0.02], ['#7C3AED', 0.05], ['#22C55E', 0.75], ['#FACC15', 0.9], ['#808080', 0.2], ['#CCCCCC', 1.0], ['#0000FF', 0.0], ['#123456', 0.45], ['rgb(200,100,50)', 0.6]];
  cases.forEach(([ink, lum], i) => s.text(`c${i}`, `Sample ${i}`, 40, 20 + i * 50, 300, 30, 20, ink, 1, 120, lum));
  return s;
})());
scenario('fonts', new Slide().text('a', 'Fine print', 100, 100, 200, 14, 7, '#111827', 1, 80, 1.0).text('b', 'Fine print', 100, 200, 200, 14, 11, '#111827', 1, 80, 1.0).text('c', 'Fine print', 100, 300, 200, 14, 12, '#111827', 1, 80, 1.0));
scenario('fonts-large-canvas', new Slide(1920, 1080).text('a', 'Fine print', 200, 200, 300, 20, 12, '#111827', 1, 100, 1.0).text('b', 'Fine print', 200, 300, 300, 40, 26, '#111827', 1, 100, 1.0), { minFontPx: 14 });
scenario('dangling', (() => {
  const s = new Slide().shape('a', 100, 200, 120, 80, '#CFE8DC').shape('b', 500, 200, 120, 80, '#CFE8DC');
  s.arrow('ok', 220, 240, 500, 240); s.arrow('lost', 100, 400, 440, 240); s.arrow('far', 100, 600, 700, 640, { arrowStart: 'arrow' }); s.arrow('plain', 50, 500, 300, 520, {}, 'line');
  s.arrow('hair', 100, 450, 300, 450, { arrowEnd: 'none', strokeWidth: 0.4 }, 'line');
  return s;
})());
scenario('narrow-empty-placeholder', new Slide().text('n', 'A long sentence squeezed into a tiny box', 100, 100, 50, 200, 20, '#111827', 7, 45, 1.0).text('e', '  ', 100, 400, 100, 20, 20, '#111827', 1, 0, 1.0)
  .text('p', 'HEADER', 100, 450, 120, 24, 20, '#111827', 1, 80, 1.0).text('ok', 'Real content here', 100, 500, 200, 24, 20, '#111827', 1, 150, 1.0));
scenario('shape-overlap', new Slide().shape('a', 100, 100, 200, 100, '#CFE8DC').shape('b', 250, 150, 200, 100, '#E8D5CF').shape('n1', 500, 100, 300, 200, '#CFE8DC').shape('n2', 550, 150, 100, 60, '#E8D5CF')
  .shape('apart', 100, 400, 200, 100, '#CFE8DC').shape('apart2', 400, 450, 200, 100, '#E8D5CF', 'circle'));
scenario('alignment', new Slide().shape('a', 100, 100, 150, 100, '#CFE8DC').shape('b', 100, 250, 150, 100, '#CFE8DC').shape('c', 102, 400, 150, 100, '#CFE8DC').shape('d', 500, 103, 100, 60, '#CFE8DC').shape('e', 650, 100, 100, 60, '#CFE8DC'));
scenario('fonts-many', new Slide().text('a', 'One', 100, 100, 100, 20, 20, '#111827', 1, 40, 1.0, { family: 'Roboto' }).text('b', 'Two', 100, 140, 100, 20, 21, '#111827', 1, 40, 1.0, { family: '"Arial", sans' })
  .text('c', 'Three', 100, 180, 100, 20, 22, '#111827', 1, 40, 1.0, { family: 'Georgia' }).text('d', 'Four', 100, 220, 100, 20, 23, '#111827', 1, 40, 1.0, { family: 'Courier' })
  .text('e', 'Five', 100, 260, 100, 20, 24, '#111827', 1, 40, 1.0).text('f', 'Six', 100, 300, 100, 20, 25, '#111827', 1, 40, 1.0).text('g', 'Seven', 100, 340, 100, 20, 26, '#111827', 1, 40, 1.0)
  .text('h', 'Eight', 100, 380, 100, 20, 27, '#111827', 1, 40, 1.0).text('i', 'Nine', 100, 420, 100, 20, 28, '#111827', 1, 40, 1.0));
scenario('tiny', (() => {
  const s = new Slide(); s.shape('ghost', 100, 100, 100, 100, '#FF0000', 'rect', 'root', { opacity: 0 }); s.shape('dot', 300, 300, 2, 2, '#FF0000'); s.shape('faint', 400, 300, 50, 50, '#FF0000', 'rect', 'root', { opacity: 0.03 });
  return s;
})());
scenario('capped', (() => { const s = new Slide(); for (let i = 0; i < 80; i += 1) s.text(`t${i}`, '', 20 + (i % 10) * 90, 20 + Math.floor(i / 10) * 70, 80, 20, 20, '#111827', 1, 0, 1.0); return s; })());
scenario('dense-objects', (() => { const s = new Slide(); for (let i = 0; i < 50; i += 1) s.shape(`d${i}`, 20 + (i % 10) * 90, 20 + Math.floor(i / 10) * 120, 60, 60, '#CFE8DC'); return s; })());
scenario('dense-words', new Slide().text('w', Array.from({ length: 130 }, (_, i) => `word${i}`).join(' '), 40, 40, 800, 500, 14, '#111827', 12, 700, 1.0));
scenario('empty', new Slide());

// ---- seeded random slides: broad coverage of rule interactions ------------------------------------------
function mulberry32(a) {
  return () => { a |= 0; a = (a + 0x6D2B79F5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
}
const FILLS = ['#CFE8DC', '#E8F1F2', '#FDE68A', '#BFDBFE', '#224466', '#FFFFFF', '#102030', 'rgba(200,30,30,0.5)', 'transparent', '#F00', 'none'];
const INKS = ['#111827', '#FFFFFF', '#CCCCCC', '#767676', '#334155', '#949494', 'rgb(10,20,30)', '#00000080', 'garbage'];
const WORDS = ['Growth', 'doubled', 'in', 'treated', 'cells', 'Header', 'Title', 'lorem ipsum dolor', 'Results', 'at', 'a', 'glance', 'p<0.05', 'n = 12', 'caption', ''];
const FAMILIES = ['Roboto', 'Arial', 'Georgia', 'Courier', '"Times New Roman", serif', 'Inter'];
const CANVASES = [[960, 672], [960, 672], [1920, 1080], [400, 300], [1280, 720]];

function randomSlide(seed) {
  const rnd = mulberry32(seed);
  const pick = (a) => a[Math.floor(rnd() * a.length)];
  const between = (lo, hi) => lo + rnd() * (hi - lo);
  const rb = (lo, hi) => Math.round(between(lo, hi) * 100) / 100;
  const [w, h] = pick(CANVASES);
  const s = new Slide(w, h);
  const count = 3 + Math.floor(rnd() * 22);
  const groups = [];
  for (let i = 0; i < count; i += 1) {
    const id = `n${seed}_${i}`;
    const kind = rnd();
    const x = rb(-0.08 * w, 0.95 * w), y = rb(-0.08 * h, 0.95 * h);
    const extra = rnd() < 0.08 ? { opacity: pick([0, 0.01, 0.03, 0.5, 1]) } : rnd() < 0.05 ? { visible: false } : {};
    if (kind < 0.30) {
      const words = Array.from({ length: 1 + Math.floor(rnd() * 8) }, () => pick(WORDS)).join(' ');
      const fontSize = pick([6, 7, 9, 11, 12, 14, 18, 20, 24, 28, 40]);
      const lines = 1 + Math.floor(rnd() * 5);
      const bw = rb(30, 0.5 * w);
      const m = s.text(id, words, x, y, bw, rb(fontSize, fontSize * lines * 1.3), fontSize, pick(INKS), lines, rb(0, bw), rnd(), {
        align: pick(['left', 'left', 'center', 'right']), family: pick(FAMILIES), style: pick(['normal', 'bold']), spread: rnd() < 0.2 ? 0.7 : rnd() * 0.1, noBg: rnd() < 0.1,
      }).last;
      Object.assign(m, extra);
    } else if (kind < 0.55) {
      s.shape(id, x, y, rb(2, 0.5 * w), rb(2, 0.4 * h), pick(FILLS), pick(['rect', 'rect', 'circle', 'rounded_rect', 'star', 'triangle']), 'root', extra);
    } else if (kind < 0.7) {
      const x2 = rb(0, w), y2 = rb(0, h);
      const m = s.arrow(id, x, y, x2, y2, { arrowEnd: pick(['arrow', 'none', undefined]), arrowStart: pick(['none', 'arrow', undefined]), strokeWidth: pick([0.5, 2, 4, undefined]) }, pick(['arrow', 'line', 'freehand'])).last;
      Object.assign(m, extra);
    } else if (kind < 0.8) {
      s.obj(id, 'image', x, y, rb(20, 0.6 * w), rb(20, 0.5 * h), {}, 'root', extra);
    } else if (kind < 0.9) {
      s.obj(id, 'group', x, y, rb(40, 0.5 * w), rb(40, 0.4 * h), {}, 'root', extra); groups.push(id);
    } else {
      const parent = groups.length ? pick(groups) : 'root';
      s.shape(id, x, y, rb(5, 0.3 * w), rb(5, 0.3 * h), pick(FILLS), 'rect', parent, extra);
    }
  }
  // a full-bleed background now and then, drawn first
  if (rnd() < 0.3) { s.nodes.root.children.unshift(`bg${seed}`); s._def(`bg${seed}`, 'rect', 'root', { fill: pick(FILLS) }); s.measured.unshift({ id: `bg${seed}`, type: 'rect', z: -1, visible: true, opacity: 1, rect: { x: 0, y: 0, width: w, height: h }, texts: [] }); }
  const options = {};
  if (rnd() < 0.3) options.ignore = [pick(config.rules).id, pick(config.rules).id];
  if (rnd() < 0.2) options.marginPercent = pick([0, 1, 3, 5]);
  if (rnd() < 0.2) options.minFontPx = pick([8, 14, 18]);
  return s.build(options);
}
for (let seed = 1; seed <= 150; seed += 1) scenarios.push({ name: `random-${seed}`, ...randomSlide(seed) });

const expected = scenarios.map((sc) => ({ name: sc.name, expected: JSON.parse(JSON.stringify(lintSlide(sc.layer, sc.measured, sc.options, config))) }));
writeFileSync(path.join(here, 'fixtures.json'), JSON.stringify(scenarios));
writeFileSync(path.join(here, 'expected.json'), JSON.stringify(expected));
const rules = new Set(expected.flatMap((e) => e.expected.issues.map((i) => i.rule)));
console.error(`wrote ${scenarios.length} fixtures; ${expected.reduce((n, e) => n + e.expected.issues.length, 0)} issues across rules: ${[...rules].sort().join(', ')}`);
const missing = config.rules.map((r) => r.id).filter((id) => !rules.has(id));
if (missing.length) console.error(`NOTE: no fixture triggers: ${missing.join(', ')}`);
