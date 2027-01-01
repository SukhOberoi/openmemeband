// LiftLog's bundled PNGs: the launcher icon (src/common/icon-128.png, a dumbbell in LiftLog's
// dark-theme primary on a dark circle) and the small "last time" clock shown under a set's reps
// (src/common/hist/*.png, LiftLog's history symbol, one per tile colour).
// Pure Node (zlib only), no downloads. Run with: node design/render-icons.mjs
//
// The band draws a palette PNG's transparent pixels black, so this writes truecolour + alpha
// (RGBA, colour type 6) like every bundled PNG, and a changed picture needs a new path, since the
// band keeps images it has drawn by their path (bandapp/README.md).
import { deflateSync } from 'node:zlib'
import { mkdirSync, writeFileSync } from 'node:fs'

const hex = (h) => [parseInt(h.substr(1, 2), 16), parseInt(h.substr(3, 2), 16), parseInt(h.substr(5, 2), 16)]

// LiftLog's default dark scheme (seed #005500): primary, surfaceContainer, and the tile text colours.
const PRIMARY = hex('#8bd978')
const CIRCLE = hex('#1e201c')

function rrect(x, y, x0, y0, x1, y1, r) {
  if (x < x0 || x > x1 || y < y0 || y > y1) return false
  const cx = Math.min(Math.max(x, x0 + r), x1 - r)
  const cy = Math.min(Math.max(y, y0 + r), y1 - r)
  return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r
}

// Unit-square shapes: does (x, y) in 0..1 belong to it.
function dumbbell(x, y) {
  return rrect(x, y, 0.24, 0.465, 0.76, 0.535, 0.01) ||
    rrect(x, y, 0.27, 0.29, 0.36, 0.71, 0.03) || rrect(x, y, 0.64, 0.29, 0.73, 0.71, 0.03) ||
    rrect(x, y, 0.18, 0.36, 0.27, 0.64, 0.03) || rrect(x, y, 0.73, 0.36, 0.82, 0.64, 0.03)
}

// Material's "history": a clock face open on the left with an arrowhead, and two hands.
function history(x, y) {
  const cx = 0.6
  const cy = 0.5
  const dx = x - cx
  const dy = y - cy
  const d = Math.sqrt(dx * dx + dy * dy)
  const a = Math.atan2(dy, dx) * 180 / Math.PI // 0 = right, 90 = down
  const ring = d >= 0.27 && d <= 0.38 && !(a > 150 && a < 200)
  // Arrowhead pointing down at the ring's left end.
  const ax = cx - 0.325
  const ay = cy + 0.02
  const arrow = y >= ay - 0.12 && y <= ay + 0.14 && Math.abs(x - ax) <= (ay + 0.14 - y) * 0.7
  const hand1 = x >= cx - 0.05 && x <= cx + 0.05 && y >= cy - 0.24 && y <= cy + 0.03
  const t = (x - cx + y - cy) / 2
  const hand2 = t >= 0 && t <= 0.16 && Math.abs((x - cx) - (y - cy)) <= 0.08 && x >= cx - 0.03 && y >= cy - 0.03
  return ring || arrow || hand1 || hand2
}

function render(size, shape, colour, circle) {
  const SS = 4
  const R = size / 2
  const pixels = Buffer.alloc(size * size * 4)
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      let inside = 0
      let lit = 0
      for (let sy = 0; sy < SS; sy++) {
        for (let sx = 0; sx < SS; sx++) {
          const px = x + (sx + 0.5) / SS
          const py = y + (sy + 0.5) / SS
          if (!circle || (px - R) * (px - R) + (py - R) * (py - R) <= R * R) inside++
          if (shape(px / size, py / size)) lit++
        }
      }
      const o = (y * size + x) * 4
      const n = SS * SS
      if (circle) {
        for (let c = 0; c < 3; c++) pixels[o + c] = Math.round(circle[c] + ((colour[c] - circle[c]) * lit) / n)
        pixels[o + 3] = Math.round((255 * inside) / n)
      } else {
        for (let c = 0; c < 3; c++) pixels[o + c] = colour[c]
        pixels[o + 3] = Math.round((255 * lit) / n)
      }
    }
  }
  return encode(size, pixels)
}

const CRC_TABLE = new Int32Array(256).map((_, n) => {
  let c = n
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
  return c
})
function crc32(buf) {
  let c = -1
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8)
  return (c ^ -1) >>> 0
}
function chunk(type, data) {
  const len = Buffer.alloc(4)
  len.writeUInt32BE(data.length)
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data])
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(body))
  return Buffer.concat([len, body, crc])
}

function encode(size, pixels) {
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(size, 0)
  ihdr.writeUInt32BE(size, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 6 // RGBA
  const raw = Buffer.alloc(size * (size * 4 + 1))
  for (let y = 0; y < size; y++) {
    raw[y * (size * 4 + 1)] = 0 // filter: none
    pixels.copy(raw, y * (size * 4 + 1) + 1, y * size * 4, (y + 1) * size * 4)
  }
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr),
    chunk('IDAT', deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

function write(rel, png) {
  const out = new URL('../src/common/' + rel, import.meta.url).pathname
  mkdirSync(out.replace(/\/[^/]+$/, ''), { recursive: true })
  writeFileSync(out, png)
  console.log('ok', out, png.length, 'bytes')
}

write('icon-128.png', render(128, dumbbell, PRIMARY, CIRCLE))
// 14 px, drawn at 14 layout px. One per reps colour: done (onPrimary), next
// (onSecondaryContainer), other (onSurfaceVariant at 80 % over the tile).
write('hist/done.png', render(14, history, hex('#003a00')))
write('hist/next.png', render(14, history, hex('#d7e8cd')))
write('hist/idle.png', render(14, history, hex('#a4a99e')))
