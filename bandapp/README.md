# Band apps

Quick apps (`.rpk`) for the Xiaomi Smart Band 10 and other capsule-screen bands (see [Screen sizes](#screen-sizes)), written for Xiaomi's Vela JS framework and built with Xiaomi's open `aiot-toolkit` (ISC).

| Folder | App | What it's for |
|---|---|---|
| `nav/` | Navigate (`club.touchtech.openmemeband.nav`) | Google Maps turn-by-turn directions. The phone opens it when directions start; it keeps the screen on and plays distinct vibration patterns for left/right/U-turn/arrival (via `2/59` or `@system.vibrator` fallback) |
| `qr/` | QR codes (`club.touchtech.openmemeband.qr`) | QR codes and barcodes synced from the phone and kept on the band, so they work with the phone away. While one shows, the screen stays on at full brightness |
| `lights/` | Lights (`club.touchtech.openmemeband.lights`) | Switch, dim and colour the lights in your Google Home. The phone does the talking to Google Home (the band has no network); one light opens straight to its power button |
| `liftlog/` | LiftLog (`club.touchtech.openmemeband.liftlog`) | Logs the sets of the current [LiftLog](https://github.com/LiamMorrow/LiftLog) workout from the band, with LiftLog's own set tiles: tap the reps to cycle them, long-press for a rep grid, tap the weight to change it. Shows the rest timer and buzzes when it's over. The phone opens it when a workout starts; it keeps the screen on while a workout shows |

## Building

CI builds every app on each run. Nightly, dev and stable builds sign them with our release key (secrets `RPK_SIGN_PRIVATE_PEM` and `RPK_SIGN_CERT_PEM` in the `signing` environment) and attach the `.rpk` files to the release next to the APK; other runs, such as pull requests, use the toolkit's debug key and publish nothing. Keep using the same key: the band may refuse to update an app whose certificate changed.

CI builds the band apps before the APK and copies Navigate's, QR codes', Lights' and LiftLog's `.rpk` into the APK's assets (`bandapps/omb-nav.rpk`, `bandapps/omb-qr.rpk`, `bandapps/omb-lights.rpk` and `bandapps/omb-liftlog.rpk`, from the generated folder `app/build/generated/bandapps`, never committed). The app then suggests them under Faces & apps and installs or updates them from there (QR codes also from its own screen). A local build has no bundled copy, so it doesn't offer that.

To check a change compiles: `npm ci --ignore-scripts && npx aiot build` inside the app's folder.

## Screen sizes

The apps are laid out in px for the Band 10's 212 × 520 screen (`config.designWidth: 212`). The framework scales every px length by the screen's width / `designWidth` (Vela docs, multi-screen adaptation: a 168 px element is 96 px wide on a 192 px screen), so on a Band 9 (192 × 490) everything is 192 / 212 of its size and fits across. Heights scale by the same factor, so a Band 9's screen is 490 × 212 / 192 = 541 px high in our layout, not 520: a taller capsule.

`shared/screen.js` reads the screen size with `@system.device` `getInfo` and, on a capsule taller than the Band 10's, gives the page that height. The pill's round ends are the same shape at any height, so:
- Navigate keeps everything under the clock where it was and moves what sits in the bottom end (progress dots, arrival line, labels) down by the difference;
- QR codes centres codes in the taller page and gives barcodes the extra height;
- LiftLog gives its set tiles the extra height and moves the ‹ n/m › row, the weight editor's buttons and the status screens' footer down.

When `getInfo` is missing, fails, or reports something that isn't a capsule (round and square watches, 336 × 480 and the like), the apps keep the Band 10 layout. On a Band 9 that leaves about 20 px unused at the bottom, as before 0.8.0 (Navigate) / 0.3.0 (QR codes). Round and square screens would need their own layout (`@media (shape: …)` or a page per shape); they're not supported.

2D codes keep whole layout px per module. On a Band 9 a module is 0.906 screen pixels per layout px, so modules come out 3 or 4 pixels wide in an even grid (4 layout px ≈ 3.6 pixels).

The launcher icon (manifest `icon`) is `common/icon-128.png`, 128 × 128, the size of the toolkit's own Vela app template. The Band 9 draws it at its pixel size: the earlier 192 × 192 icon filled its whole width. 128 px is a cautious guess, not a size matched to the stock icons.

Not yet seen on a band: `@system.device` `getInfo` (and its `screenWidth` / `screenHeight`), the taller-page layout, and the 128 px icon on either band. Until checked, the Band 10 layout is the one confirmed.

On the Redmi Watch 5 Lite, a user reported that installing a band app fails with an error. We don't know why yet; the device registry marks band apps as failing there (`bandAppsFail`).

## Talking to the phone

Apps talk to OpenMemeBand through `@system.interconnect`. On the wire that's type 20 (docs/protocol/spec-watchfaces-apps.md §2.3):
- 20/4 opens an app.
- Each time an app starts, the band asks whether its phone side is there (20/6), and the phone says yes (20/7, status 1). Until then `send` fails with 1006 "not connected".
- 20/8 carries phone → band messages and 20/9 band → phone messages, with no acks.

Payloads are UTF-8 JSON with a `t` field naming the message. On the band, `onmessage` gets `{data: "<the JSON text>"}`.

The band drops what an app sends in its first moments (the probe lost its first two messages; Navigate's `hello` once never arrived). So every app opens its link with `bandapp/shared/link.js`:
- the app sends `hello` right away, every 1.5 s, and whenever a phone message arrives, at most 6 times per connection, until the phone answers `welcome`;
- every `hello` carries `l`, a random launch id made once per launch of the app (each `createLink`), so the phone can take repeated hellos with the same `l` as one and a new `l` as a new launch. Phone versions that don't know it ignore the extra field;
- the phone (`BandAppLink.kt`) answers every `hello` from our apps with `welcome`, then hands the `hello` to the app's handler;
- the page passes in `require('@system.interconnect')`, since the toolkit only maps `@system` modules inside the app's own folder.

`import { createLink } from '../../../../shared/link.js'` from a page; `createLink(interconnect, {hello, onMessage, onOpen, onClose})` returns `{send, stop}`.

Seen on a Band 10 (firmware 3.2.7, Vela 3.6.1, API level 2):
- no `system.fetch`, so the phone is the only way to get data;
- `getReadyState` keeps saying 2 even after `onopen`, so go by `onopen`;
- `diagnosis` isn't there.

### Navigate's messages

| Direction | `t` | Fields |
|---|---|---|
| phone → band | `nav` | `d` distance to the next step, `i` instruction or road, `e` arrival line(s), `p` trip progress 0–100 (−1 if unknown), `k` arrow key, `tc` (0.7.0, when Maps colours its trip bar by traffic) 15 colours, one per progress dot, `""` where traffic is normal, `v` (0.9.0) vibration cue code (`l`/`r`/`u`/`s`/`a`) when the band should play it via `@system.vibrator`, or `""` when the phone handles vibration via `2/59` (or vibration is off); plus `g` when the arrow changes: 32 rows of 8 hex digits, a 1-bit 32 × 32 arrow drawn with blocks |
| phone → band | `end` / `idle` | Directions finished (Navigate closes 8 s later; optional `v` cue code for arrival fallback in 0.9.0) / none running |
| phone → band | `clock` | `o` the phone's UTC offset in minutes, `h24` its 12/24-hour setting; sent with each hello, for the clock at the top (0.6.0) |
| band → phone | `hello` | App opened: send the current step (answered with `welcome`, see above) |
| band → phone | `need` | Got a new arrow key without its picture: resend |

Navigate 0.1.0 also took a PNG and showed it as a `data:` URI image, which froze the Band 10. Don't load images sent from the phone that way.

Navigate 0.3.0 uses the Halo design: the arrow on a 180 px round plate that turns green within 50 m (150 ft) of the turn, the distance split into a big number and its unit, a 15-dot progress arc in the bottom of the pill, and screens for waiting, idle, arrived and phone disconnected. Its status icons are PNGs bundled in the rpk (`src/common/status/`), the first bundled images we ship.

The turn is always Maps' own arrow. Navigate 0.4.0–0.4.2 tried our own bundled turn icons chosen from the instruction text; they were removed in 0.5.0 because reading the text can pick the wrong turn, while Maps' picture can't. Turn vibration classification (0.9.0) follows the same rule: Maps' 32 × 32 arrow bitmap is authoritative for turn direction, and instruction text is only used for arrival phrasing (in the live-update layout) or when no arrow bitmap is available.

Bundled PNGs must be truecolour with an alpha channel (RGBA). The band draws a palette PNG's transparent pixels black (Navigate 0.4.0 showed black squares behind every icon). `nav/design/render-status-icons.mjs` writes RGBA. The band also seems to keep an image it has drawn by its path, even across a reinstall: after 0.4.1 replaced the palette PNGs, the start icon (seen under 0.4.0) still had its black box while new ones were fine. So when bundled images change, move them to a new path (0.4.2 renamed `icons/` to `status/`).

### QR codes' messages

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 1, the protocol version); answered with `welcome`, then `list` |
| phone → band | `list` | `c`: the whole list in order, at most 30 `{i id, n name, r revision}`. The band keeps it as its index, deletes saved codes whose id isn't in it, and asks for the rest with `need`. A rename only changes `n`, so it never makes the band refetch |
| band → phone | `need` | `i`: ids the band has no code for, or an older revision of. Asked again 4 s later for those still missing, at most 3 times per `list`; also when a code that should be saved turns out to be missing as it's opened |
| phone → band | `code` | `i`, `r`; `k` `m` (2D matrix, square modules) or `b` (1D barcode, turned so the bars run across: `w` 1, one row per module); `w` × `h` modules; `g` the bitmap, `h` rows of ceil(`w`/4) hex digits, most significant bit leftmost, 1 = dark, rows run together; `x` (optional) the text under a barcode. For `m` the phone includes the quiet zone; for `b` the band adds it above and below |
| phone → band | `show` | `i`: open that code now (sent after the phone opens the app from "Show on band"); if its `code` hasn't come yet it shows "Getting it from your phone…" until it does |

The band saves the index as `idx`, each code as `c.<id>` (the `code` message's fields as JSON) and `have`, `{id: revision}` of the codes it has saved, in `@system.storage`. Without storage it works from what the phone sends while it's open. Names and contents are only shown, never sent back.

Codes are drawn like Navigate's arrow: black blocks on a white panel, one per run of dark modules, a run identical to the one in the row above merged into it. 2D codes get floor(200 / `w`) px modules; barcodes 180 px bars, floor(288 / `h`) px each on a Band 10 (the 320 px panel less its 16 px quiet zones; a taller page adds its extra height). A random-looking QR needs about 100 blocks at version 3 (29 modules with the quiet zone) and about 770 at version 10 (65), so the phone keeps codes small: it refuses a 2D code whose modules would be under 4 px (anything bigger than a version 7 QR code, 45 modules) and a barcode whose bars would be under 2 px (more than 154 modules). It encodes QR codes at the lowest error correction, which gives the biggest modules.

### Lights' messages

The band can't reach the network, so Lights only shows what the phone says. The phone side (`SmartLights.kt`) asks Google Home through `GoogleHomeLights.kt`, which is only built with the Home APIs SDK ([docs/google-home.md](../docs/google-home.md)).

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 1, the protocol version); answered with `welcome`, then `lights` |
| band → phone | `get` | Send `lights` again (sent when the app comes back from the background) |
| phone → band | `lights` | `s`: `ok`, `setup` (Google Home not connected on the phone, or this build can't reach it), `none` (no lights in the home) or `error`. With `ok`, `l`: at most 12 `{i id, n name, on, b brightness 1–100 or −1 if it can't dim, o online}`, plus for lights that can change colour (0.2.0): `ct` `[warmest, coolest]` kelvin when it can change its white, `hs` true when it can take any hue, `k` its white in kelvin, `h` its hue in degrees (0–359), `m` `ct` or `hs` for which it's showing. Also sent whenever Google Home reports a change while the app has been used in the last 10 minutes |
| band → phone | `set` | `i` and one of `on` (true/false), `b` (1–100, which also turns the light on, as in Google Home), `k` (a white in kelvin, in 100 K steps) or `h` (a fully saturated hue in degrees) |
| phone → band | `light` | One light's new state after a `set` (`i n on b o`, as in `lights`) |
| phone → band | `fail` | `i`: the `set` for that light didn't go through; optional `m` to show |

The band shows a change as soon as it's tapped and keeps it over any `lights` list until the phone answers with `light` or `fail`, or for 8 s; then it goes back to what the phone last said.

Brightness and colour each have their own screen with a 320 px vertical bar: the value is wherever the finger is (`offsetY` on an empty touch area over the bar, divided by the screen's width / 212 for other bands), shown live while it moves, and sent once as it lifts, so a drag is one Google Home command. Brightness runs 1 % (bottom) to 100 % (top); whites run warmest (bottom) to coolest (top) within the light's `ct`; colours run red round to red. The colour screen has White and Colour tabs when the light does both.

### LiftLog's messages

The phone side is `LiftLogBridge.kt`, which talks to LiftLog itself with Android broadcasts guarded by LiftLog's `com.limajuice.liftlog.permission.CONTROL_WORKOUT` permission. LiftLog owns the workout: the band only sends "this exercise, this set, this action" and shows what LiftLog sends back. A workout goes one exercise per message, and after a change the phone only sends the messages whose content changed (it remembers what it sent this connection; a `hello` resets that).

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | `v` 1, `l` the launch id (see above; the phone takes repeated hellos with the same `l` within 1.5 s as one, a new `l` always as a new launch). Answered with `welcome`, then the whole state (`w` and every `x`, or `none`); the phone also asks LiftLog for a fresh state |
| phone → band | `w` | Workout header: `id`, `name`, `next` `{e, s}` (the set LiftLog would do next, or null), `rest` `{start, min, max}` (epoch ms: rest started, minimum over, maximum over; null when no timer runs), `c` the exercise count |
| phone → band | `x` | One exercise: `i` its index, `n` name, `k` `w` (weighted) or `c` (cardio). Weighted: `res` `weighted`/`bodyweight`/`none`, `inc` the weight step and `u` `kg`/`lb`/`""`, and `sets`, each `{r reps done or null, t the target as LiftLog writes it ("8", "6-8"), tm the target's max, w the weight as a decimal string, p last session's reps or null}`. Cardio: `cd` sets done of `ct` |
| phone → band | `none` | No workout to show; `why` `idle` (none open), `perm` (OpenMemeBand lacks LiftLog's permission) or `app` (LiftLog not installed) |
| phone → band | `end` | The workout just finished |
| band → phone | `tap` | `e`, `s`, `n` the exercise's name, `from` the reps shown (or null): the reps were tapped |
| band → phone | `reps` | `e`, `s`, `n`, `from`, `to` (null clears): picked in the rep grid |
| band → phone | `weight` | `e`, `s`, `n`, `from` and `to` decimal strings, `apply` `thisSet`/`uncompletedSets`/`allSets` |
| band → phone | `need` | `i`: exercise indexes the band lacks; the phone resends those `x` |

The phone passes `tap`, `reps` and `weight` on to LiftLog unchanged. LiftLog ignores a command whose `n` or `from` doesn't match what it has (the band was out of date) and broadcasts its state anyway.

A malformed set in an `x` shows as an empty `-/?` tile that can't be edited, so the sets after it keep their indexes.

The band shows its own change straight away and lets the next `x` overwrite it:
- a tap cycles the reps by LiftLog's rule: empty → the target's max (`tm`), then one less each tap, 0 → empty;
- the rep grid and the weight editor remember the exercise's name and the set's value as they open. On saving, the edit is dropped (with a note at the top) if another exercise now sits at that index, and the remembered value goes as `from`. Their buttons ignore taps for 0.4 s after they open, so the finger that opened them can't pick a number or Clear;
- the rep grid has 4 numbers a row (LiftLog's has 7), at most 6 rows, from 0 to a few past the target (later rows win when the target is high, as in LiftLog);
- the weight editor (its own screen) steps by `inc` (2.5 when it's 0, like LiftLog's) and sends one `weight` on Save. Its scopes are LiftLog's: This set, Remaining sets (only while some set isn't done) and All sets, starting on This set for a done set and Remaining sets otherwise. Negative weights are allowed, as in LiftLog (assisted bodyweight).

Since the phone only sends what changed, a refused command, which leaves LiftLog's state as it was, brings no `x` back. So after each command the band waits 3 s for an `x` of that exercise and otherwise asks for it with `need`. After a header it waits 1.5 s for the `x` messages that follow, then asks for any still missing, up to 3 times, 3 s apart.

What the band shows:
- one exercise at a time: the rest timer (or the workout's name) at the top, the exercise's name, its set tiles sized to fill the screen (0.2.0): up to 3 sets stack full width, 4 to 6 go two to a row, and the tiles and their text grow to fill the height; from 7 sets on they keep the smallest size, two to a row, and scroll, and ‹ n/m › at the bottom (a left/right swipe does the same). It starts on `next` and follows it to the next exercise as sets are logged, but not while the user is editing: while a sheet is open, within 2.5 s of touching a set, or while a command waits for its `x`. Otherwise a correction tap right after an exercise's last set (which moves `next` on, and supersets move it every set) would land on the next exercise. The move happens once the user stops; moving by hand cancels it. Cardio is read-only: a strip of its sets and "n of m sets done";
- the tiles are LiftLog's `PotentialSetDisplay` in LiftLog's default dark theme (seed `#005500`): reps `-/8` on top, last session's reps with a clock under them when known, the weight below (`BW`, `BW +10 kg` for bodyweight; no weight part when resistance is `none`). A done set is bold on primary, the next set is on secondaryContainer with a primary outline (LiftLog pulses it);
- the rest timer counts down locally from `rest` like LiftLog's: grey to the minimum, green to the maximum, then orange counting up. One long buzz when the minimum is over (unless it equals the maximum), two when the maximum is. A rest already past a threshold when it arrives doesn't buzz;
- screens for waiting for the phone, `none` (each `why` with a hint), finished (closes 10 s later) and phone disconnected.

While a workout shows, the screen stays on. The band saves the last workout as `ws` in `@system.storage` and shows it at launch until the phone answers; edits wait for the phone (the top line says so), since what's saved may be stale. `none` and `end` delete it. Long-press uses the framework's `longpress` event; a tap that ends a long-press isn't counted as a tap.

LiftLog's bundled PNGs (`src/common/icon-128.png` and the clock under the reps, `src/common/hist/`) come from `liftlog/design/render-icons.mjs`, RGBA like the others.

Not yet seen on a band: all of LiftLog. In particular `longpress` and `swipe` on the band (a right swipe may be taken by the system as Back), the `scroll` of tiles, and the per-corner `border-*-radius` of the tiles and grid.

### Google Maps' notification

Two layouts, both handled in `MapsNavigation.kt`:
- **Live update** (Android 16+, the layout on our test phone): category `navigation`, `ProgressStyle` template, `android.text` empty. The distance to the next step is `android.shortCriticalText` (the status-bar chip; sometimes empty), the instruction is the title, the arrival line is the sub-text (no "·"), and `android.progress` / `android.progressMax` is how far along the trip is.
- **Older**: distance in the title, road in the text, "13 min · 4.6 km · 11:55 ETA" in the sub-text.

Either way the turn is only in the large icon.
