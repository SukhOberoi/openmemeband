// LiftLog's workout on the band: the state the phone sends (bandapp/README.md, "LiftLog's
// messages"), the commands the band sends back, and what the page shows. Plain functions with no
// framework or @system modules, so they can be tested with node.
//
// LiftLog owns the workout. The band applies its own change straight away, by LiftLog's rules,
// and lets the next 'x' from the phone overwrite it.

// ---- decimals (weights come as plain decimal strings: "100", "102.5", "-20") ----

function decimals(s) {
  const i = s.indexOf('.')
  return i < 0 ? 0 : s.length - i - 1
}

function cleanDec(s) {
  if (typeof s === 'number' && isFinite(s)) s = String(s)
  if (typeof s !== 'string') return null
  s = s.trim()
  return /^-?\d+(\.\d+)?$/.test(s) || /^-?\.\d+$/.test(s) ? s : null
}

// "102.50" -> "102.5", "-0" -> "0", "100.0" -> "100".
export function normDec(s) {
  const c = cleanDec(s)
  if (c === null) return ''
  const neg = c[0] === '-'
  let body = neg ? c.substr(1) : c
  if (body[0] === '.') body = '0' + body
  let [int, frac] = body.split('.')
  int = int.replace(/^0+(?=\d)/, '')
  frac = (frac || '').replace(/0+$/, '')
  const out = frac ? int + '.' + frac : int
  return neg && /[1-9]/.test(out) ? '-' + out : out
}

// a + sign * b, exact for the few decimal places weights have. "" counts as 0.
export function decAdd(a, b, sign) {
  const x = cleanDec(a) || '0'
  const y = cleanDec(b) || '0'
  const d = Math.min(8, Math.max(decimals(x), decimals(y)))
  const k = Math.pow(10, d)
  const n = Math.round(parseFloat(x) * k) + (sign < 0 ? -1 : 1) * Math.round(parseFloat(y) * k)
  const neg = n < 0
  let digits = String(Math.abs(n))
  if (d > 0) {
    while (digits.length <= d) digits = '0' + digits
    digits = digits.substr(0, digits.length - d) + '.' + digits.substr(digits.length - d)
  }
  return normDec((neg ? '-' : '') + digits)
}

// Weight strings compare as decimal numbers ("100" equals "100.0"); "" only equals "".
export function decEq(a, b) {
  const x = normDec(a)
  const y = normDec(b)
  return x === y
}

// ---- reps ----

// Tapping a set's reps, as LiftLog's withCycledRepCount: empty -> the target's max, 0 -> empty,
// otherwise one less.
export function cycleReps(r, tm) {
  if (r === null || r === undefined) return typeof tm === 'number' && tm >= 0 ? tm : 0
  if (r <= 0) return null
  return r - 1
}

// The rep grid: PER_ROW numbers a row, enough rows to go a few past the target, at most
// MAX_ROWS (later rows win, as in LiftLog's QuickReps). Each cell {n, done, target, pos}, pos
// naming the rounded corner it takes ('tl', 'tr', 'bl', 'br' or '').
export const GRID_PER_ROW = 4
export const GRID_MAX_ROWS = 6

export function repGrid(tm, r) {
  const target = typeof tm === 'number' && tm >= 0 ? tm : 0
  const rowsToReach = Math.ceil((target + 4) / GRID_PER_ROW)
  const rowCount = Math.max(1, Math.min(rowsToReach, GRID_MAX_ROWS))
  const first = Math.max(0, rowsToReach - rowCount) * GRID_PER_ROW
  const rows = []
  for (let row = 0; row < rowCount; row++) {
    const cells = []
    for (let col = 0; col < GRID_PER_ROW; col++) {
      const n = first + row * GRID_PER_ROW + col
      let pos = ''
      if (row === 0 && col === 0) pos = 'tl'
      else if (row === 0 && col === GRID_PER_ROW - 1) pos = 'tr'
      else if (row === rowCount - 1 && col === 0) pos = 'bl'
      else if (row === rowCount - 1 && col === GRID_PER_ROW - 1) pos = 'br'
      cells.push({ n, done: n === r, target: n === target && n !== r, pos })
    }
    rows.push(cells)
  }
  return rows
}

// ---- the state ----

export function emptyModel() {
  return { id: null, name: '', next: null, rest: null, c: 0, ex: [] }
}

function cleanNext(n) {
  if (!n || typeof n !== 'object') return null
  if (typeof n.e !== 'number' || typeof n.s !== 'number') return null
  return { e: n.e, s: n.s }
}

function cleanRest(r) {
  if (!r || typeof r !== 'object') return null
  if (typeof r.start !== 'number' || typeof r.min !== 'number' || typeof r.max !== 'number') return null
  return { start: r.start, min: r.min, max: Math.max(r.min, r.max) }
}

function cleanReps(v) {
  return typeof v === 'number' && v >= 0 && Math.floor(v) === v ? v : null
}

// A malformed set becomes an empty placeholder in its place ('bad'), so the sets after it keep
// their indexes; it can't be edited.
function cleanSet(s) {
  if (!s || typeof s !== 'object' || s.bad) return { r: null, t: '?', tm: 0, w: '', p: null, bad: true }
  const tm = cleanReps(s.tm)
  return {
    r: cleanReps(s.r),
    t: typeof s.t === 'string' ? s.t : tm !== null ? String(tm) : '',
    tm: tm === null ? 0 : tm,
    w: normDec(s.w),
    p: cleanReps(s.p)
  }
}

// One exercise from an 'x' message (or storage), or null if it can't be shown.
export function cleanExercise(x) {
  if (!x || typeof x !== 'object' || typeof x.n !== 'string') return null
  if (x.k === 'c') {
    const ct = cleanReps(x.ct) || 0
    return { n: x.n, k: 'c', cd: Math.min(cleanReps(x.cd) || 0, ct), ct }
  }
  if (x.k !== 'w' || !Array.isArray(x.sets)) return null
  const res = x.res === 'bodyweight' || x.res === 'none' ? x.res : 'weighted'
  const inc = normDec(x.inc)
  return {
    n: x.n,
    k: 'w',
    res,
    inc: inc && !decEq(inc, '0') ? inc.replace(/^-/, '') : '2.5',
    u: x.u === 'kg' || x.u === 'lb' ? x.u : '',
    sets: x.sets.map(cleanSet)
  }
}

// A 'w' header. A new workout id drops the exercises of the old one. Returns the exercise
// indexes still missing.
export function applyHeader(model, w) {
  const id = typeof w.id === 'string' ? w.id : null
  if (id !== model.id) model.ex = []
  model.id = id
  model.name = typeof w.name === 'string' ? w.name : ''
  model.next = cleanNext(w.next)
  model.rest = cleanRest(w.rest)
  const c = typeof w.c === 'number' && w.c >= 0 ? Math.floor(w.c) : 0
  model.c = c
  if (model.ex.length > c) model.ex.length = c
  return missing(model)
}

// An 'x' message. False if it doesn't fit (bad index or fields).
export function applyExercise(model, x) {
  const i = x && typeof x.i === 'number' ? x.i : -1
  if (i < 0 || Math.floor(i) !== i || i > 200) return false
  const ex = cleanExercise(x)
  if (!ex) return false
  if (i >= model.c) model.c = i + 1
  while (model.ex.length < i) model.ex.push(null)
  model.ex[i] = ex
  return true
}

export function missing(model) {
  const out = []
  for (let i = 0; i < model.c; i++) if (!model.ex[i]) out.push(i)
  return out
}

function setAt(model, e, s) {
  const ex = model.ex[e]
  if (!ex || ex.k !== 'w') return null
  const set = ex.sets[s]
  return set && !set.bad ? set : null
}

// What an editor sheet showed when it opened: the exercise's name and the set's value. Saving
// checks the name still sits at e (exercises may be reordered or inserted meanwhile) and sends
// the shown value as 'from'.
export function snapshot(model, e, s, field) {
  const set = setAt(model, e, s)
  if (!set) return null
  return { e, s, n: model.ex[e].n, from: set[field] }
}

// The set a snapshot was taken of, or null if exercise e is no longer the one it named.
function snapSet(model, snap) {
  const set = setAt(model, snap.e, snap.s)
  return set && model.ex[snap.e].n === snap.n ? set : null
}

// Tapping a set's reps: applies it to the model and returns the command for the phone (null if
// there's no such set).
export function tapSet(model, e, s) {
  const set = setAt(model, e, s)
  if (!set) return null
  const from = set.r
  set.r = cycleReps(from, set.tm)
  return { t: 'tap', e, s, n: model.ex[e].n, from }
}

// Picking reps in the grid (to null clears them), for the set the grid was opened on. Null
// (nothing changes) if that exercise has moved away from its index.
export function setReps(model, snap, to) {
  const set = snapSet(model, snap)
  if (!set) return null
  set.r = to === null || to === undefined ? null : cleanReps(to)
  return { t: 'reps', e: snap.e, s: snap.s, n: snap.n, from: snap.from, to: set.r }
}

export const APPLY = ['thisSet', 'uncompletedSets', 'allSets']

// The weight editor's scopes for set s, and the one it starts on: LiftLog only offers
// "Remaining sets" while some set isn't done, and starts on "This set" for a done set.
export function weightScopes(ex, s) {
  const remaining = ex.sets.some((x) => x.r === null)
  const scopes = remaining ? APPLY.slice() : ['thisSet', 'allSets']
  const set = ex.sets[s]
  return { scopes, initial: set && set.r !== null ? 'thisSet' : 'uncompletedSets' }
}

// Which sets a weight change reaches (LiftLog's withWeight).
export function setsReached(ex, s, apply) {
  return ex.sets.map((x, k) => (apply === 'allSets' ? true : apply === 'uncompletedSets' ? x.r === null : k === s))
}

// Saving the weight editor opened with snapshot snap: applies it and returns the command, or
// null when nothing would change or the exercise has moved away from its index.
export function setWeight(model, snap, to, apply) {
  const set = snapSet(model, snap)
  if (!set) return null
  const s = snap.s
  if (APPLY.indexOf(apply) < 0) apply = 'thisSet'
  const ex = model.ex[snap.e]
  const value = normDec(to)
  const reached = setsReached(ex, s, apply)
  let changes = false
  ex.sets.forEach((x, k) => { if (reached[k] && !decEq(x.w, value)) changes = true })
  if (!changes) return null
  ex.sets.forEach((x, k) => { if (reached[k]) x.w = value })
  return { t: 'weight', e: snap.e, s, n: snap.n, from: snap.from, to: value, apply }
}

// ---- following LiftLog's next set ----

// How long after the user last touched a set (or a sheet) the view may move on by itself.
export const FOLLOW_QUIET_MS = 2500

// Whether the view should jump to the exercise LiftLog will do next (pending, or -1 for none)
// now. Never while the user is editing: a sheet is open, a set was touched in the last
// FOLLOW_QUIET_MS, or a command hasn't been answered yet. Otherwise a correction tap right after
// the last set of an exercise (which moves 'next' on) would land on the next exercise's tiles.
// Returns {follow: true}, {follow: false, wait: ms to ask again} or {follow: false} (nothing to do).
export function followNow(o) {
  if (o.pending < 0 || o.pending === o.view) return { follow: false }
  if (o.sheet || o.unconfirmed) return { follow: false, wait: 500 }
  const quiet = o.lastTouch + FOLLOW_QUIET_MS - o.now
  if (quiet > 0) return { follow: false, wait: quiet }
  return { follow: true }
}

// ---- what the page shows ----

// A weight as LiftLog's WeightFormat: {v, u}, or null when the exercise has no weight.
export function weightText(w, res, u) {
  if (res === 'none') return null
  const n = normDec(w)
  if (res === 'bodyweight') {
    if (!n || decEq(n, '0')) return { v: 'BW', u: '' }
    return { v: 'BW ' + (n[0] === '-' ? n : '+' + n), u }
  }
  return { v: n || '-', u: n ? u : '' }
}

// The editor's big number: the weight, signed for bodyweight, and the line under it.
export function weightBig(w, res, u) {
  const n = normDec(w) || '0'
  if (res === 'bodyweight') {
    if (decEq(n, '0')) return { v: 'BW', u: 'bodyweight' }
    return { v: n[0] === '-' ? n : '+' + n, u: (u ? u + ' ' : '') + 'on bodyweight' }
  }
  return { v: n, u }
}

// The tiles of a weighted exercise, cols to a row. state: 'done' (reps filled), 'next' (the set
// LiftLog would do next) or ''.
export function tileRows(ex, e, next, cols = 2) {
  const tiles = ex.sets.map((set, s) => {
    const done = set.r !== null
    const isNext = !done && !!next && next.e === e && next.s === s
    const wt = weightText(set.w, ex.res, ex.u)
    return {
      s,
      state: done ? 'done' : isNext ? 'next' : '',
      reps: done ? String(set.r) : '-',
      target: '/' + set.t,
      prev: set.p === null ? '' : String(set.p),
      w: wt ? wt.v : '',
      u: wt ? wt.u : '',
      hasW: !!wt
    }
  })
  const rows = []
  for (let k = 0; k < tiles.length; k += cols) rows.push(tiles.slice(k, k + cols))
  return rows
}

// Tile size for n sets in a tile area avail px high: up to 3 sets stack full width, 4 to 6 go two
// to a row, and both grow to fill the height; from 7 sets the tiles keep their smallest size and scroll.
export function tileLayout(n, avail) {
  const cols = n <= 3 ? 1 : 2
  const rows = Math.max(1, Math.ceil(n / cols))
  const fit = Math.floor((avail - TILE_GAP * (rows - 1)) / rows)
  const h = n > 6 ? TILE_MIN_H : Math.max(TILE_MIN_H, Math.min(fit, cols === 1 ? 150 : 168))
  const tall = h >= 130
  const wh = tall ? 44 : 34
  // Font sizes: as big as the tile's height allows, but a half-width tile must still fit "10/8-10" on one line.
  const wide = cols === 1
  const repsFs = wide ? (tall ? 40 : h >= 105 ? 30 : 24) : tall ? 28 : 24
  return {
    cols,
    w: wide ? 184 : 88,
    h,
    wh,
    rh: h - wh - 2,
    repsFs,
    targetFs: repsFs >= 40 ? 22 : repsFs >= 30 ? 18 : repsFs >= 28 ? 16 : 15,
    prevFs: tall ? 16 : 13,
    unitFs: tall ? 14 : 11,
    weightFs: wide ? (tall ? 22 : 18) : tall ? 18 : 15
  }
}

export const TILE_GAP = 8
const TILE_MIN_H = 96

// "1:05", "12:00", "1:02:03".
export function formatSpan(ms) {
  let t = Math.max(0, Math.floor(ms / 1000))
  const h = Math.floor(t / 3600)
  t -= h * 3600
  const m = Math.floor(t / 60)
  const s = t - m * 60
  const ss = s < 10 ? '0' + s : String(s)
  if (h > 0) return h + ':' + (m < 10 ? '0' + m : m) + ':' + ss
  return m + ':' + ss
}

// The rest timer at `now`, as LiftLog's RestTimer: 'resting' counts down to the minimum rest,
// 'ready' down to the maximum, 'over' counts up past it. A fixed rest (min === max) has no
// 'ready' window.
export function restPhase(rest, now) {
  if (!rest) return null
  if (now < rest.min) return { phase: 'resting', text: formatSpan(rest.min - now + 999) }
  if (now < rest.max) return { phase: 'ready', text: formatSpan(rest.max - now + 999) }
  return { phase: 'over', text: '+' + formatSpan(now - rest.max) }
}
