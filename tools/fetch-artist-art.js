/*
 * Artist photos for Drift.
 *
 * Drift has no INTERNET permission and never will: it is an offline player. So the pictures are
 * fetched here, on a computer, and pushed to the device as ordinary files. Run this again whenever
 * the library grows — it only fetches what is missing, and never touches a file you put there
 * yourself.
 *
 *     node tools/fetch-artist-art.js            fetch what's missing, then push
 *     node tools/fetch-artist-art.js --no-push  fetch only
 *     node tools/fetch-artist-art.js --force    re-fetch everything, including what's already here
 *
 * The names come from the device itself (the album-artist tag of every song), so the list is
 * exactly the one Drift groups its artists by. The pictures come from Deezer's open search API:
 * no key, no account, 1000×1000 squares. Apple is the wrong door — its free search API returns
 * album art only, and artist artwork needs a developer token behind a paid account.
 *
 * A picture is only kept when Deezer's name for the artist matches the tag outright. For a
 * collaboration tag ("A.R. Rahman, Arijit Singh"), the lead name is tried on its own, and again
 * only an exact match counts. Anything else is left alone: Drift falls back to the artist's first
 * album cover, which is what it does today.
 */

const fs = require("fs");
const path = require("path");
const os = require("os");
const { execFileSync } = require("child_process");

const OUT = path.join(__dirname, "artists");
const DEVICE_DIR = "/storage/emulated/0/Drift/artists";
const ADB = process.env.ADB || path.join(os.homedir(), "AppData/Local/Android/Sdk/platform-tools/adb.exe");

const force = process.argv.includes("--force");
const push = !process.argv.includes("--no-push");

// Not an artist anyone has a face for.
const SKIP = new Set(["", "null", "<unknown>", "unknown artist", "various artists", "various", "va", "soundtrack", "original soundtrack"]);
// The grey silhouette Deezer serves when it has no photograph of an artist (1000×1000).
const PLACEHOLDERS = new Set(["cf0b6a5247e606f67470140451774cb5"]);
// Where a collaboration tag breaks into names. The lead one is the one with a face on the card.
const SPLIT = /\s*(?:[,;/~]|\bfeat\.?\b|\bft\.?\b|\bwith\b|&|\+)\s*/i;

const adb = (...args) => execFileSync(ADB, args, { encoding: "utf8", maxBuffer: 64 << 20 });

/**
 * The file name a picture is stored under, and the one Drift looks for: the artist's name with its
 * accents dropped, lowercased, and everything that is not a letter or a digit turned into a dash.
 * "A. R. Rahman" and "A.R. Rahman" land on the same file on purpose — they are the same person.
 * A name with no Latin letters at all (Devanagari, Malayalam, Japanese) has no readable slug, so it
 * falls back to the hash Java would give it, which is what Drift computes on its side.
 */
function slug(name) {
    const stripped = name.normalize("NFD").toLowerCase();
    let out = "";
    for (const c of stripped) {
        if (/[a-z0-9]/.test(c)) out += c;
        else if (out && !out.endsWith("-")) out += "-";
    }
    out = out.replace(/^-+|-+$/g, "");
    return out || "x" + javaHash(name);
}

/** java.lang.String.hashCode, as an unsigned hex string. Drift computes the same thing. */
function javaHash(s) {
    let h = 0;
    for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
    return (h >>> 0).toString(16);
}

/** Loose enough to forgive punctuation and case, strict enough that it is still the same name. */
const fold = (s) =>
    s.normalize("NFD").toLowerCase().replace(/[^a-z0-9]/g, "");

async function deezer(name) {
    const url = "https://api.deezer.com/search/artist?limit=10&q=" + encodeURIComponent(name);
    const res = await fetch(url, { headers: { "User-Agent": "Drift/1.0" } });
    if (!res.ok) throw new Error(`deezer ${res.status}`);
    const json = await res.json();
    const want = fold(name);
    // Several artists can share a name exactly — there is an "Adele" with 527 listeners sitting
    // above the one with twelve thousand. Deezer's order is not a ranking, so take the one the
    // most people follow: in a personal library that is overwhelmingly the one meant.
    const hits = (json.data || []).filter((a) => fold(a.name) === want);
    hits.sort((a, b) => (b.nb_fan || 0) - (a.nb_fan || 0));
    const hit = hits[0];
    return hit ? { name: hit.name, url: hit.picture_xl || hit.picture_big } : null;
}

async function download(url, file) {
    const res = await fetch(url, { headers: { "User-Agent": "Drift/1.0" } });
    if (!res.ok) throw new Error(`image ${res.status}`);
    const buf = Buffer.from(await res.arrayBuffer());
    // Deezer answers for an artist it has no photograph of with a grey silhouette, which is worse
    // than the album cover Drift would otherwise fall back to. It is byte-for-byte the same image
    // every time, so it is recognised by its hash rather than guessed at by size.
    const md5 = require("crypto").createHash("md5").update(buf).digest("hex");
    if (buf.length < 4000 || PLACEHOLDERS.has(md5)) return false;
    fs.writeFileSync(file, buf);
    return true;
}

function artistNames() {
    const raw = adb("shell", "content", "query", "--uri", "content://media/external/audio/media", "--projection", "album_artist");
    const names = new Set();
    // adb hands back CRLF; a JS "." stops at the \r, so the line endings go first.
    for (const line of raw.replace(/\r/g, "").split("\n")) {
        const m = line.match(/album_artist=(.*)/);
        if (!m) continue;
        const n = m[1].trim();
        if (!SKIP.has(n.toLowerCase())) names.add(n);
    }
    return [...names].sort((a, b) => a.localeCompare(b));
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const runCatching = (f) => { try { return f(); } catch { return undefined; } };

(async () => {
    fs.mkdirSync(OUT, { recursive: true });
    const names = artistNames();
    console.log(`${names.length} artists tagged on the device\n`);

    const exact = [], lead = [], missed = [], kept = [];
    let done = 0;

    for (const name of names) {
        done++;
        const file = path.join(OUT, slug(name) + ".jpg");
        if (!force && fs.existsSync(file)) { kept.push(name); continue; }
        // Forced: the old picture goes first, so that one rejected this time (a placeholder, or a
        // namesake with more listeners that turned out to have no photograph) does not linger.
        if (force) runCatching(() => fs.rmSync(file, { force: true }));

        let hit = null, how = "exact";
        try {
            hit = await deezer(name);
            if (!hit) {
                const first = name.split(SPLIT)[0].trim();
                if (first && first.length > 2 && fold(first) !== fold(name)) {
                    hit = await deezer(first);
                    if (hit) how = "lead";
                }
            }
        } catch (e) {
            console.log(`  ! ${name}: ${e.message}`);
        }

        if (hit && (await download(hit.url, file).catch(() => false))) {
            (how === "exact" ? exact : lead).push(name);
            process.stdout.write(`\r${done}/${names.length}  ${how === "lead" ? "↳ " : "  "}${name.slice(0, 48).padEnd(50)}`);
        } else {
            missed.push(name);
            process.stdout.write(`\r${done}/${names.length}  ${"".padEnd(50)}`);
        }
        await sleep(120); // Deezer's open API is rate limited; this stays well under it.
    }

    console.log("\n");
    console.log(`matched outright     ${exact.length}`);
    console.log(`matched lead artist  ${lead.length}`);
    console.log(`already had a file   ${kept.length}`);
    console.log(`no picture           ${missed.length}  (these keep their album cover)`);
    if (lead.length) {
        console.log("\nlead-artist matches — the photo is of the first name only:");
        for (const n of lead) console.log("  " + n);
    }
    if (missed.length) {
        fs.writeFileSync(path.join(__dirname, "artists-missing.txt"), missed.join("\n") + "\n");
        console.log(`\nthe ones with no picture are listed in tools/artists-missing.txt`);
        console.log(`drop a square jpg into tools/artists named after the artist and re-run:`);
        for (const n of missed.slice(0, 8)) console.log(`  ${slug(n)}.jpg   ${n}`);
        if (missed.length > 8) console.log(`  …and ${missed.length - 8} more`);
    }

    if (push) {
        console.log(`\npushing to ${DEVICE_DIR}`);
        // This folder is a copy of tools/artists and nothing else: clearing it first means a
        // picture dropped here, or one that stopped matching, does not linger on the device.
        adb("shell", "rm", "-rf", DEVICE_DIR);
        adb("shell", "mkdir", "-p", DEVICE_DIR);
        adb("push", OUT + "/.", DEVICE_DIR);
        const n = adb("shell", `ls -1 ${DEVICE_DIR} | wc -l`).trim();
        console.log(`${n} pictures on the device`);
    }
})();
