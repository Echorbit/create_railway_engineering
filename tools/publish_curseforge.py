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
import subprocess
import sys
import tempfile
import time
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


# CurseForge sits behind a Cloudflare filter that does not look at the User-Agent alone: the TLS
# fingerprint of Python's own HTTP client is refused with an HTML challenge before the request
# reaches the API, while curl with the same headers gets JSON back. Every call therefore goes
# through curl; without it a failed upload reads as an invalid token when it is really the
# transport being blocked.
USER_AGENT = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")


def request(path: str, data: bytes | None = None, content_type: str | None = None) -> dict:
    """Call the legacy API and return the decoded JSON, or exit with CurseForge's own message.

    The token and the accept header are passed to curl on stdin rather than on the command line,
    so the credential does not show up in the process list.
    """
    # The response body goes to its own file and only the status code is printed, because the body
    # of a successful call is JSON that may itself contain newlines.
    body_file, response_path = tempfile.mkstemp(prefix="cre-response-", suffix=".json")
    os.close(body_file)
    command = ["curl", "-sS", "-m", "300", "-A", USER_AGENT, "--config", "-",
               "-o", response_path, "-w", "%{http_code}", API + path]
    configuration = ['header = "X-Api-Token: ' + token() + '"',
                     'header = "Accept: application/json"']
    if content_type:
        configuration.append('header = "Content-Type: ' + content_type + '"')

    request_path = None
    if data is not None:
        handle, request_path = tempfile.mkstemp(prefix="cre-upload-", suffix=".bin")
        with os.fdopen(handle, "wb") as sink:
            sink.write(data)
        tail = command.index(API + path)
        command[tail:tail] = ["--data-binary", "@" + request_path]

    # The challenge the filter returns is intermittent - the same request usually succeeds a few
    # seconds later - so an HTML 403 is retried before it is reported.
    attempts = 3
    for attempt in range(1, attempts + 1):
        try:
            finished = subprocess.run(command, input="\n".join(configuration) + "\n",
                                      capture_output=True, text=True, timeout=330)
            with open(response_path, encoding="utf-8", errors="replace") as source:
                payload = source.read()
        except FileNotFoundError as error:
            os.unlink(response_path)
            if request_path:
                os.unlink(request_path)
            raise SystemExit("curl is required to reach the API; it is not on PATH") from error

        code = int(finished.stdout.strip() or 0)
        stopped_early = code == 403 and "<html" in payload.lower()
        if stopped_early and attempt < attempts:
            time.sleep(2 * attempt)
            continue
        break

    os.unlink(response_path)
    if request_path:
        os.unlink(request_path)

    if code >= 400 or finished.returncode != 0:
        detail = payload.strip()[:500] or finished.stderr.strip()[:500]
        try:
            message = json.loads(payload or "{}").get("errorMessage")
        except ValueError:
            message = None
        if message:
            detail = message
        if stopped_early:
            detail = (f"an HTML page, not JSON, {attempts} times in a row - the request never "
                      f"reached the API, so this is not a token problem. Retry later.")
        raise SystemExit(f"CurseForge answered {code}: {detail}")
    return json.loads(payload) if payload.strip() else {}


def game_version_ids(wanted_minecraft: str, wanted_loader: str) -> list[int]:
    """Resolve the ids the upload endpoint wants: one game version, one loader, both environments.

    The endpoint takes ids, not names, and the three groups are read by type name from
    ``/game/version-types``. Two traps are worth writing down, because both were hit while
    uploading 1.21.1-beta.1:

    * ``1.21.1`` exists three times in the version table - once under ``Minecraft 1.21`` and twice
      under the legacy and ``Addons`` types. Name matching alone sends all three.
    * The loader must be the plain ``NeoForge`` entry (type ``Modloader``), not a build such as
      ``21.1.266``. Those builds live under an internal type the table does not list, and the API
      rejects them with "belongs to an invalid dependency" unless the project declares NeoForge
      as a relation, which a mod does not.

    The endpoint also refuses a file that names no environment, so Client and Server are added:
    the jar is a normal mod and works on both sides.
    """
    versions = _data(request("/game/versions"))
    types = _data(request("/game/version-types"))
    type_names = {int(t["id"]): str(t.get("name", "")) for t in types}

    def ids_in(group: str, accept=lambda entry: True) -> list[int]:
        return [
            int(e["id"]) for e in versions
            if type_names.get(int(e.get("gameVersionTypeID", -1)), "") == group and accept(e)
        ]

    minecraft_types = {tid for tid, name in type_names.items() if name.startswith("Minecraft")}
    minecraft = [
        int(e["id"]) for e in versions
        if str(e.get("name", "")) == wanted_minecraft
        and int(e.get("gameVersionTypeID", -1)) in minecraft_types
    ]
    if not minecraft:
        raise SystemExit(f"CurseForge has no game version named {wanted_minecraft!r}")

    loader = ids_in("Modloader", lambda e: str(e.get("slug", "")).lower() == wanted_loader)
    environments = ids_in("Environment")
    if not loader:
        raise SystemExit(f"CurseForge has no modloader named {wanted_loader!r}")
    if not environments:
        raise SystemExit("CurseForge listed no Environment versions; the upload needs one")

    chosen = minecraft[0]
    print(f"resolved {wanted_minecraft} -> id {chosen}, {wanted_loader} -> {loader}, "
          f"environment -> {environments}")
    return [chosen] + loader + environments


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
    parser.add_argument("--loader", default="neoforge", help="modloader slug, e.g. neoforge")
    parser.add_argument("--game-versions", default=None,
                        help="comma-separated ids, overriding the names when the lookup fails")
    parser.add_argument("--dry-run", action="store_true", help="print the request without sending")
    parser.add_argument("--resolve-only", action="store_true",
                        help="print the resolved version ids and stop, without uploading")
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
                "gameVersionNames": [args.minecraft,
                                     f"{args.loader} (resolved to ids on upload)",
                                     "Client, Server"],
                "relations": RELATIONS,
            },
        }, indent=2))
        print("dry run: nothing was sent")
        return

    if args.game_versions:
        ids = [int(part) for part in args.game_versions.split(",") if part.strip()]
    else:
        ids = game_version_ids(args.minecraft, args.loader)
    if args.resolve_only:
        print("version ids: " + ",".join(str(part) for part in ids) + " (nothing uploaded)")
        return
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
