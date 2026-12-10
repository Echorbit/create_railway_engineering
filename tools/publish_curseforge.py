"""Upload a built jar to CurseForge, as a beta file by default.

Why a script and not Gradle: this project is built with javac by ``build_offline.py``, so there
is no Gradle daemon to hang a publishing plugin on. The CurseForge upload endpoint is a single
multipart POST and needs nothing else.

Before running, generate a token at https://www.curseforge.com/account/api-tokens and put it in
the environment; the token is not read from a file and is never written to the repository.

    CURSEFORGE_API_TOKEN=... python tools/publish_curseforge.py \
        --changelog docs/release-notes/1.21.1-beta.1.md

The changelog is a document written for the file page, not the repository's CHANGELOG.md cut to a
version: docs/release-notes/TEMPLATE.md says what goes in it and why.

The jar defaults to the newest ``create_railway_engineering-*.jar`` in the Downloads folder,
which is where ``build_offline.py`` leaves its output.

The upload is reviewed by CurseForge before it appears. A successful POST therefore means
"accepted for review", not "published"; the script prints the new file id.
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

API = "https://minecraft.curseforge.com/api"
PROJECT_ID = "1850661"
MOD_NAME = "create_railway_engineering"

# The file relations this project can honestly declare on CurseForge. SimuRail is not hosted
# there - it is distributed from the author's GitHub Actions builds - so it is named in the
# description instead of being declared as a relation that cannot resolve.
RELATIONS = {
    "projects": [
        {"slug": "create", "type": "requiredDependency"},
    ]
}


def token() -> str:
    value = os.environ.get("CURSEFORGE_API_TOKEN", "").strip()
    if not value:
        raise SystemExit("CURSEFORGE_API_TOKEN is not set. Generate one at "
                         "https://www.curseforge.com/account/api-tokens")
    return value


def request(path: str, data: bytes | None = None, content_type: str | None = None) -> dict:
    headers = {"X-Api-Token": token(), "Accept": "application/json"}
    if content_type:
        headers["Content-Type"] = content_type
    req = urllib.request.Request(API + path, data=data, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=120) as response:
            body = response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", "replace")[:500]
        raise SystemExit(f"CurseForge answered {error.code}: {detail}") from error
    return json.loads(body) if body.strip() else {}


def game_version_ids(wanted_minecraft: str, wanted_loader: str) -> list[int]:
    """Resolve the numeric ids the upload endpoint expects.

    The endpoint takes ids, not names. Names are read from the same API the website uses, which
    is why the pair is resolved rather than hardcoded: CurseForge adds a loader build every few
    weeks and a hardcoded id silently stops matching. Loader entries are told apart from game
    entries by the type table, because both carry a plain name like ``21.1.266``.
    """
    versions = _data(request("/game/versions"))
    types = _data(request("/game/version-types"))
    loader_types = {
        int(entry["id"]) for entry in types
        if "neoforge" in f"{entry.get('name', '')} {entry.get('slug', '')}".lower()
    }
    minecraft_ids = [int(e["id"]) for e in versions if str(e.get("name", "")) == wanted_minecraft]
    loader_ids = [
        int(entry["id"]) for entry in versions
        if int(entry.get("gameVersionTypeID", -1)) in loader_types
        and str(entry.get("name", "")).startswith(wanted_loader)
    ]
    if not minecraft_ids:
        raise SystemExit(f"CurseForge has no game version named {wanted_minecraft!r}")
    if not loader_ids:
        print(f"warning: no NeoForge {wanted_loader}.x entry found; the file will carry the "
              f"game version only. Pass --game-versions to set the ids by hand.")
    return minecraft_ids + loader_ids


def _data(payload) -> list[dict]:
    return payload if isinstance(payload, list) else payload.get("data", [])


def multipart(metadata: dict, path: str) -> tuple[bytes, str]:
    boundary = "----cre" + uuid.uuid4().hex
    body = bytearray()

    def field(name: str, value: str) -> None:
        body.extend(f"--{boundary}\r\n".encode())
        body.extend(f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode())
        body.extend(value.encode("utf-8"))
        body.extend(b"\r\n")

    field("metadata", json.dumps(metadata))

    filename = os.path.basename(path)
    body.extend(f"--{boundary}\r\n".encode())
    body.extend(
        f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'.encode())
    body.extend(b"Content-Type: application/java-archive\r\n\r\n")
    body.extend(open(path, "rb").read())
    body.extend(b"\r\n")
    body.extend(f"--{boundary}--\r\n".encode())
    return bytes(body), f"multipart/form-data; boundary={boundary}"


def newest_jar() -> str:
    pattern = os.path.join(os.path.expanduser("~"), "Downloads", f"{MOD_NAME}-*.jar")
    jars = sorted(glob.glob(pattern), key=os.path.getmtime)
    if not jars:
        raise SystemExit(f"no {MOD_NAME}-*.jar in Downloads; run tools/build_offline.py first")
    return jars[-1]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--file", default=None, help="jar to upload (default: newest in Downloads)")
    parser.add_argument("--changelog", default=None, help="markdown or text changelog file")
    parser.add_argument("--release-type", default="beta", choices=["alpha", "beta", "release"])
    parser.add_argument("--display-name", default=None, help="name shown on the file page")
    parser.add_argument("--minecraft", default="1.21.1")
    parser.add_argument("--loader", default="21.1", help="NeoForge build prefix, e.g. 21.1")
    parser.add_argument("--game-versions", default=None,
                        help="comma-separated ids, overriding the names when the lookup fails")
    parser.add_argument("--dry-run", action="store_true", help="print the request without sending")
    args = parser.parse_args()

    jar = args.file or newest_jar()
    if not os.path.isfile(jar):
        raise SystemExit(f"no such file: {jar}")

    changelog = "See the project description and the commit history for this build."
    if args.changelog:
        changelog = open(args.changelog, encoding="utf-8").read().strip()
        if not changelog:
            raise SystemExit("the changelog file is empty; CurseForge rejects a blank changelog")

    if args.dry_run:
        print(json.dumps({
            "project": PROJECT_ID,
            "file": jar,
            "metadata": {
                "changelog": changelog,
                "changelogType": "markdown" if args.changelog else "text",
                "displayName": args.display_name or os.path.basename(jar)[:-4],
                "releaseType": args.release_type,
                "gameVersionNames": [args.minecraft, f"NeoForge {args.loader}.x (resolved on upload)"],
                "relations": RELATIONS,
            },
        }, indent=2))
        print("dry run: nothing was sent")
        return

    if args.game_versions:
        ids = [int(part) for part in args.game_versions.split(",") if part.strip()]
    else:
        ids = game_version_ids(args.minecraft, args.loader)
    metadata = {
        "changelog": changelog,
        "changelogType": "markdown" if args.changelog else "text",
        "displayName": args.display_name or os.path.basename(jar)[:-4],
        "releaseType": args.release_type,
        "gameVersions": ids,
        "relations": RELATIONS,
    }
    body, content_type = multipart(metadata, jar)
    result = request(f"/projects/{PROJECT_ID}/upload-file", body, content_type)
    print(f"uploaded {os.path.basename(jar)} as {args.release_type}; file id {result.get('id')}")
    print("CurseForge reviews new files before they appear on the project page.")


if __name__ == "__main__":
    sys.exit(main())
