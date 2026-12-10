# CurseForge project page: the fields and the copy

What to type where, once. The description body lives beside this file in `description.md` and is
pasted whole - English first, Chinese after the rule.

## Project

| Field | Value |
| --- | --- |
| Name | `Create: Railway Engineering` |
| Summary | `Railway equipment for Create: driver's consoles, retarders, track circuits, point machines, and an automatic unit that plans and runs a train.` |
| Categories | `Technology`, `Player Transport` |
| License | `Apache-2.0` (matches `META-INF/LICENSE` in the jar) |
| Source | `https://github.com/Echorbit/create_railway_engineering` |
| Issues | `https://github.com/Echorbit/create_railway_engineering/issues` |
| Avatar | `docs/icon.png` - 400 x 400, as the project page requires |
| Screenshots | at least two, in game: a console in use, and the ATC unit's window with a plan on it |

The name carries no game name and no version number, and the summary is one sentence: a reader
deciding whether to click needs to know it is railway equipment for Create, not that it is
experimental or which build this is. "Experimental" belongs in the description's first line, where
`description.md` already has it.

## Files

Upload with `tools/publish_curseforge.py`; it resolves the game version and loader ids at upload time
and declares Create as a required dependency.

    CURSEFORGE_API_TOKEN=... python tools/publish_curseforge.py \
        --changelog docs/release-notes/1.21.1-beta.1.md \
        --display-name "1.21.1-beta.1"

- Release type `beta`. A new project needs one reviewed Release or Beta before the CurseForge App
  will offer it; an Alpha only ever appears on the website.
- Every file must carry its game version and its loader (NeoForge 21.1.x). An untagged file reads as
  incompatible to the client, whatever the jar says.
- Display name per file, not the same string on every upload.
- The changelog is `docs/release-notes/<version>.md`, written for the file page. `TEMPLATE.md` beside
  it says what goes in it.

## Before the first upload

- [ ] Avatar is exactly 400 x 400 (`docs/icon.png` is - it is also the jar's own logo).
- [ ] Two or three screenshots, in game, not of a model viewer.
- [ ] Description pasted from `description.md`, English first.
- [ ] License set to Apache-2.0 on the project page.
- [ ] No download link in the description body; the source and issue links are project fields, and
      the description ends at the status paragraph.
- [ ] The jar is built by `tools/build_offline.py`, which does not leave `__MACOSX` or `.DS_Store`
      in the archive; a zip made by Finder or Explorer can, and that alone is grounds for refusal.

## After uploading

The file is `Under Review`. A refusal names what to change - change it and resubmit the same file
rather than deleting and uploading again, which loses the position in the queue. The whitelist that
skips manual review is assessed quarterly and wants, among other things, a run of files that passed
first time and more than a thousand downloads; there is nothing to do about it on the first upload.

## Version numbering

`mod_version` in `gradle.properties` is the only place a version is written; `build_offline.py`
substitutes it into `neoforge.mods.toml` and the manifest, and names the jar from it. 1.21.0 was the
last number that was never uploaded, so the first file is 1.21.1-beta.1: a beta numbered below a
release it follows would sort under it on the file list for the rest of the project's life.
