# Release notes template

Copy this file to `<version>.md` in this folder, fill it in, and hand it to the uploader:

    CURSEFORGE_API_TOKEN=... python tools/publish_curseforge.py \
        --changelog docs/release-notes/<version>.md

The whole file becomes the file page's changelog, so it has to stand on its own: a reader arriving
from CurseForge has not read the repository and will not follow a link to do it. Keep it under about
8 KB — the field is a changelog, not the changelog. The detail stays in `CHANGELOG.md`, which is
linked at the end.

What each part is for:

- **First paragraph** — what this build is, in one breath. No version numbers, no "we are excited".
- **Second paragraph** — one sentence on what the version's own claim is, and what it is not. A beta
  says what it was proven on; a release says what changed since the last one.
- **Requires / Optional** — copied from `META-INF/neoforge.mods.toml`, with the version range a
  reader can act on, and one clause per optional mod saying what stops working without it.
- **Highlights** — six to nine entries, each a heading and two or three sentences: what a player can
  now do, and why the old way was worse. Bold the heading's first clause only.
- **Changed** — things that moved or went away, including anything a returning player would trip on.
- **Known limitations** — what does not work, stated plainly. A limitation named here is not a bug
  report waiting to happen; one that is left out is.
- **Full changelog** — one link, last.

Do not carry a section across from the previous release because it is still true. A changelog entry
is about what changed in this build; if nothing changed, there is no entry.

# <version>

<One paragraph: what this build is.>

<One paragraph: what this version claims, and what it does not.>

**Requires** <Minecraft version>, <loader version>, <required mod> <range>.

**Optional**
- <mod> <range> — <what stops working without it>.
- <mod> <range> — <what stops working without it>.

## Highlights

- **<First clause in bold.>** <Two or three sentences: what is possible now, and what was wrong
  before.>

- **<First clause in bold.>** <...>

## Changed

- <What moved or went away, and what a returning player would notice.>

## Known limitations

- **<The limitation, in a phrase.>** <What a player will hit, and what to do about it.>

## Full changelog

Every change with its reasoning: <https://github.com/Echorbit/create_railway_engineering/blob/main/CHANGELOG.md>
