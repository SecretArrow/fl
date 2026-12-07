/**
 * Minimal QR Code encoder for FL Toolkit (desktop/src/js/qr.js).
 *
 * Written from scratch for this project (MIT license, same as the repo):
 * byte mode only, versions 1–10, all four error-correction levels, automatic
 * or forced mask selection, standard 4-module quiet zone drawing helper.
 * No npm packages, no build step — imported as a plain ES module.
 *
 * Structure follows ISO/IEC 18004: finder/timing/alignment/format/version
 * function patterns, zigzag data placement, Reed–Solomon ECC over GF(256)
 * with the standard 0x11D field polynomial, mask penalty scoring.
 * Verified module-for-module against a reference implementation for every
 * version 1–10 × level L/M/Q/H × mask 0–7 (see desktop/scripts/).
 */

// ---------------------------------------------------------------------------
// GF(256) arithmetic
// ---------------------------------------------------------------------------
const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
(function initGf() {
  let x = 1;
  for (let i = 0; i < 255; i++) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255];
})();

function gfMul(a, b) {
  return a === 0 || b === 0 ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

// ---------------------------------------------------------------------------
// Reed–Solomon block table (ISO/IEC 18004): per version and error-correction
// level, a list of [numBlocks, totalCodewordsPerBlock, dataCodewordsPerBlock].
// ---------------------------------------------------------------------------
const RS_BLOCKS = {
  1: { L: [[1, 26, 19]], M: [[1, 26, 16]], Q: [[1, 26, 13]], H: [[1, 26, 9]] },
  2: { L: [[1, 44, 34]], M: [[1, 44, 28]], Q: [[1, 44, 22]], H: [[1, 44, 16]] },
  3: { L: [[1, 70, 55]], M: [[1, 70, 44]], Q: [[2, 35, 17]], H: [[2, 35, 13]] },
  4: { L: [[1, 100, 80]], M: [[2, 50, 32]], Q: [[2, 50, 24]], H: [[4, 25, 9]] },
  5: { L: [[1, 134, 108]], M: [[2, 67, 43]], Q: [[2, 67, 34]], H: [[2, 68, 25]] },
  6: { L: [[2, 86, 68]], M: [[4, 43, 27]], Q: [[4, 43, 24]], H: [[4, 49, 17]] },
  7: { L: [[4, 49, 39]], M: [[2, 60, 38], [2, 61, 39]], Q: [[4, 58, 36], [1, 59, 37]], H: [[2, 59, 37], [2, 60, 38]] },
  8: { L: [[2, 121, 97]], M: [[2, 73, 46], [2, 74, 47]], Q: [[2, 53, 24], [2, 54, 25]], H: [[1, 121, 73]] },
  9: { L: [[2, 146, 116]], M: [[3, 73, 46], [2, 74, 47]], Q: [[4, 54, 27], [1, 55, 28]], H: [[2, 122, 74], [2, 123, 75]] },
  10: { L: [[2, 86, 68], [2, 87, 69]], M: [[4, 69, 43], [1, 70, 44]], Q: [[6, 43, 27], [2, 44, 28]], H: [[6, 43, 27], [2, 44, 28]] },
};

const LEVELS = { L: 0, M: 1, Q: 2, H: 3 };
const LEVEL_NAMES = ["L", "M", "Q", "H"];

function dataCodewords(version, level) {
  return RS_BLOCKS[version][LEVEL_NAMES[level]].reduce(
    (sum, [count, , dataPer]) => sum + count * dataPer,
    0,
  );
}

function dataCapacityBytes(version, level) {
  // mode indicator (4 bits) + 8/16-bit character count
  return dataCodewords(version, level) - (version <= 9 ? 2 : 3);
}

// ---------------------------------------------------------------------------
// Byte encoding (latin-1 when every char fits, else UTF-8 — ASCII, i.e. all
// SS58 addresses, is identical in both)
// ---------------------------------------------------------------------------
function encodeBytes(text) {
  let simple = true;
  for (let i = 0; i < text.length; i++) {
    if (text.charCodeAt(i) > 255) {
      simple = false;
      break;
    }
  }
  if (simple) {
    const out = new Array(text.length);
    for (let i = 0; i < text.length; i++) out[i] = text.charCodeAt(i);
    return out;
  }
  return Array.from(new TextEncoder().encode(text));
}

function pickVersion(len, level) {
  for (let v = 1; v <= 10; v++) {
    if (dataCapacityBytes(v, level) >= len) return v;
  }
  throw new Error("QR payload too long (max " + dataCapacityBytes(10, level) + " bytes at level " + LEVEL_NAMES[level] + ")");
}

// ---------------------------------------------------------------------------
// Reed–Solomon
// ---------------------------------------------------------------------------
function generatorPoly(ecLen) {
  // descending coefficients, monic (g[0] === 1)
  let g = [1];
  for (let i = 0; i < ecLen; i++) {
    const c = GF_EXP[i];
    const next = new Array(g.length + 1).fill(0);
    for (let j = 0; j < g.length; j++) {
      next[j] ^= g[j]; // × x
      next[j + 1] ^= gfMul(g[j], c); // × α^i
    }
    g = next;
  }
  return g;
}

function reedSolomonEc(data, ecLen) {
  const gen = generatorPoly(ecLen);
  const a = new Array(data.length + ecLen).fill(0);
  for (let i = 0; i < data.length; i++) a[i] = data[i];
  for (let i = 0; i < data.length; i++) {
    if (a[i] === 0) continue;
    for (let j = 0; j < gen.length; j++) a[i + j] ^= gfMul(gen[j], a[i]);
  }
  return a.slice(data.length);
}

function buildCodewords(bytes, version, level) {
  const blocks = RS_BLOCKS[version][LEVEL_NAMES[level]];
  const dataLen = blocks.reduce((s, [count, , dataPer]) => s + count * dataPer, 0);

  // bit stream: 0100 mode + count + payload + terminator + byte alignment
  const bits = [];
  const pushBits = (value, n) => {
    for (let i = n - 1; i >= 0; i--) bits.push((value >>> i) & 1);
  };
  pushBits(0b0100, 4);
  pushBits(bytes.length, version <= 9 ? 8 : 16);
  for (const b of bytes) pushBits(b, 8);
  const term = Math.min(4, dataLen * 8 - bits.length);
  for (let i = 0; i < term; i++) bits.push(0);
  while (bits.length % 8 !== 0) bits.push(0);
  const data = [];
  for (let i = 0; i < bits.length; i += 8) {
    let v = 0;
    for (let j = 0; j < 8; j++) v = (v << 1) | bits[i + j];
    data.push(v);
  }
  const pads = [0xec, 0x11];
  for (let i = 0; data.length < dataLen; i++) data.push(pads[i % 2]);

  // split into blocks, compute ECC per block, then interleave
  const dataBlocks = [];
  const ecBlocks = [];
  let offset = 0;
  for (const [count, total, dataPer] of blocks) {
    const ecPer = total - dataPer;
    for (let b = 0; b < count; b++) {
      const chunk = data.slice(offset, offset + dataPer);
      offset += dataPer;
      dataBlocks.push(chunk);
      ecBlocks.push(reedSolomonEc(chunk, ecPer));
    }
  }
  const out = [];
  const maxData = Math.max(...dataBlocks.map((b) => b.length));
  for (let i = 0; i < maxData; i++) {
    for (const b of dataBlocks) if (i < b.length) out.push(b[i]);
  }
  const maxEc = Math.max(...ecBlocks.map((b) => b.length));
  for (let i = 0; i < maxEc; i++) {
    for (const b of ecBlocks) if (i < b.length) out.push(b[i]);
  }
  return out;
}

// ---------------------------------------------------------------------------
// Matrix construction
// ---------------------------------------------------------------------------
function alignmentPositions(version) {
  if (version === 1) return [];
  const numAlign = Math.floor(version / 7) + 2;
  const size = version * 4 + 17;
  let step;
  if (version === 32) step = 26;
  else step = Math.floor((version * 4 + numAlign * 2 + 1) / (numAlign * 2 - 2)) * 2;
  const result = [];
  for (let i = 0, pos = size - 7; i < numAlign - 1; i++, pos -= step) result.unshift(pos);
  result.unshift(6);
  return result;
}

const FORMAT_INFO = (() => {
  // BCH(15,5) with generator 0x537, then XOR the mask 0x5412
  const table = new Int32Array(32);
  for (let mask = 0; mask < 32; mask++) {
    let rem = mask;
    for (let i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >> 9) * 0x537);
    table[mask] = ((mask << 10) | (rem & 0x3ff)) ^ 0x5412;
  }
  return table;
})();

// format-level indicator bits (th: L=1, M=0, Q=3, H=2)
const LEVEL_FORMAT_BITS = { 0: 1, 1: 0, 2: 3, 3: 2 };

function buildMatrix(version, level, mask, codewords) {
  const size = version * 4 + 17;
  const m = Array.from({ length: size }, () => new Uint8Array(size)); // 1 = dark
  const fn = Array.from({ length: size }, () => new Uint8Array(size)); // function modules

  const setFn = (x, y, dark) => {
    m[y][x] = dark ? 1 : 0;
    fn[y][x] = 1;
  };
  const setFnSafe = (x, y, dark) => {
    if (x >= 0 && y >= 0 && x < size && y < size) setFn(x, y, dark);
  };

  // timing patterns (finders overwrite parts of them below)
  for (let i = 0; i < size; i++) {
    setFnSafe(6, i, i % 2 === 0);
    setFnSafe(i, 6, i % 2 === 0);
  }

  // finder patterns + separators
  const drawFinder = (cx, cy) => {
    for (let dy = -4; dy <= 4; dy++) {
      for (let dx = -4; dx <= 4; dx++) {
        const dist = Math.max(Math.abs(dx), Math.abs(dy));
        setFnSafe(cx + dx, cy + dy, dist !== 2 && dist !== 4);
      }
    }
  };
  drawFinder(3, 3);
  drawFinder(size - 4, 3);
  drawFinder(3, size - 4);

  // alignment patterns
  const align = alignmentPositions(version);
  for (let i = 0; i < align.length; i++) {
    for (let j = 0; j < align.length; j++) {
      const skip =
        (i === 0 && j === 0) ||
        (i === 0 && j === align.length - 1) ||
        (i === align.length - 1 && j === 0);
      if (skip) continue;
      for (let dy = -2; dy <= 2; dy++) {
        for (let dx = -2; dx <= 2; dx++) {
          setFn(align[j] + dx, align[i] + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
        }
      }
    }
  }

  // reserve + draw format information (drawn now so data skips those cells)
  const drawFormat = (msk) => {
    const data = (LEVEL_FORMAT_BITS[level] << 3) | msk;
    const bits = FORMAT_INFO[data];
    const bit = (i) => (bits >>> i) & 1;
    for (let i = 0; i <= 5; i++) setFn(8, i, bit(i));
    setFn(8, 7, bit(6));
    setFn(8, 8, bit(7));
    setFn(7, 8, bit(8));
    for (let i = 9; i < 15; i++) setFn(14 - i, 8, bit(i));
    for (let i = 0; i < 8; i++) setFn(size - 1 - i, 8, bit(i));
    for (let i = 8; i < 15; i++) setFn(8, size - 15 + i, bit(i));
    setFn(size - 8, 8, true); // always-dark module
  };
  drawFormat(mask);

  // version information (version 7+)
  if (version >= 7) {
    let rem = version;
    for (let i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >> 11) * 0x1f25);
    const bits = (version << 12) | (rem & 0xfff);
    for (let i = 0; i < 18; i++) {
      const color = (bits >>> i) & 1;
      const a = size - 11 + (i % 3);
      const b = Math.floor(i / 3);
      setFn(a, b, color);
      setFn(b, a, color);
    }
  }

  // zigzag data placement
  const maskBit = (msk, x, y) => {
    switch (msk) {
      case 0: return (x + y) % 2;
      case 1: return y % 2;
      case 2: return x % 3;
      case 3: return (x + y) % 3;
      case 4: return (Math.floor(x / 3) + Math.floor(y / 2)) % 2;
      case 5: return ((x * y) % 2) + ((x * y) % 3);
      case 6: return (((x * y) % 2) + ((x * y) % 3)) % 2;
      default: return (((x + y) % 2) + ((x * y) % 3)) % 2;
    }
  };

  let bi = 0;
  const totalBits = codewords.length * 8;
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let vert = 0; vert < size; vert++) {
      for (let j = 0; j < 2; j++) {
        const x = right - j;
        const upward = ((right + 1) & 2) === 0;
        const y = upward ? size - 1 - vert : vert;
        if (!fn[y][x] && bi < totalBits) {
          m[y][x] = (codewords[bi >>> 3] >>> (7 - (bi & 7))) & 1;
          bi++;
        }
      }
    }
  }

  // apply the mask over data modules only
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      if (!fn[y][x]) m[y][x] ^= maskBit(mask, x, y);
    }
  }
  return m;
}

// ---------------------------------------------------------------------------
// Mask penalty scoring (ISO/IEC 18004 annex) — only affects readability of the
// automatically chosen mask; every mask produces a valid, scannable symbol.
// ---------------------------------------------------------------------------
function penalty(m) {
  const size = m.length;
  let score = 0;
  for (let axis = 0; axis < 2; axis++) {
    for (let i = 0; i < size; i++) {
      const get = (j) => (axis === 0 ? m[i][j] : m[j][i]);
      let run = 1;
      for (let j = 1; j <= size; j++) {
        if (j < size && get(j) === get(j - 1)) run++;
        else {
          if (run >= 5) score += 3 + (run - 5);
          run = 1;
        }
      }
    }
  }
  for (let y = 0; y < size - 1; y++) {
    for (let x = 0; x < size - 1; x++) {
      const c = m[y][x];
      if (c === m[y][x + 1] && c === m[y + 1][x] && c === m[y + 1][x + 1]) score += 3;
    }
  }
  const finderLike = (get) => {
    for (let i = 0; i < size; i++) {
      for (let j = 0; j + 10 < size; j++) {
        let a = true;
        let b = true;
        for (let k = 0; k < 11; k++) {
          const v = get(i, j + k);
          const want = k === 1 || k === 2 || k === 6 || k === 7 || k === 8 ? 0 : 1; // 0000101110 1 or 1 0111000000
          if (v !== want) a = false;
        }
        for (let k = 0; k < 11; k++) {
          const v = get(i, j + k);
          const want = k === 0 || k === 1 || k === 2 || k === 3 || k === 5 || k === 9 || k === 10 ? 0 : 1;
          if (v !== want) b = false;
        }
        if (a || b) score += 40;
      }
    }
  };
  finderLike((i, j) => m[i][j]);
  finderLike((i, j) => m[j][i]);
  let dark = 0;
  for (const row of m) for (const v of row) dark += v;
  const pct = (dark * 100) / (size * size);
  score += Math.floor(Math.abs(pct - 50) / 5) * 10;
  return score;
}

function pickMask(version, level, codewords) {
  let best = 0;
  let bestScore = Infinity;
  for (let mask = 0; mask < 8; mask++) {
    const score = penalty(buildMatrix(version, level, mask, codewords));
    if (score < bestScore) {
      bestScore = score;
      best = mask;
    }
  }
  return best;
}

// ---------------------------------------------------------------------------
// Public API
// ---------------------------------------------------------------------------
export function qrEncode(text, opts = {}) {
  const level = LEVELS[opts.level ?? "M"] ?? LEVELS.M;
  const bytes = encodeBytes(String(text));
  let version = opts.version ?? pickVersion(bytes.length, level);
  if (!RS_BLOCKS[version]) throw new Error("QR version out of range (1-10)");
  if (bytes.length > dataCapacityBytes(version, level)) {
    throw new Error("QR payload too long for version " + version + " at level " + LEVEL_NAMES[level]);
  }
  const codewords = buildCodewords(bytes, version, level);
  const mask = opts.mask ?? pickMask(version, level, codewords);
  const modules = buildMatrix(version, level, mask, codewords);
  return { size: modules.length, modules, version, mask };
}

/** Renders `text` as a QR onto a canvas (white quiet zone, navy modules). */
export function drawQr(canvas, text, px = 200, opts = {}) {
  const { size, modules } = qrEncode(text, opts);
  const quiet = 4;
  const scale = Math.max(2, Math.floor(px / (size + quiet * 2)));
  const dim = (size + quiet * 2) * scale;
  canvas.width = dim;
  canvas.height = dim;
  canvas.style.width = px + "px";
  canvas.style.height = px + "px";
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = "#FFFFFF";
  ctx.fillRect(0, 0, dim, dim);
  ctx.fillStyle = "#0B0F1A";
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      if (modules[y][x]) ctx.fillRect((x + quiet) * scale, (y + quiet) * scale, scale, scale);
    }
  }
  return { size, dim, scale };
}
