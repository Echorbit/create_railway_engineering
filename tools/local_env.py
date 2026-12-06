"""Machine-specific paths, resolved without storing them in the repository.

The scripts in this folder need things that only exist on a developer's machine: a JDK,
Create's jar, the mods folder of a test instance. Hard-coding any of that would publish the
author's drive letters and home directory, so every script asks this module instead.

Lookup order for each key:

1. ``tools/local_paths.json``, which is git-ignored and written once per machine;
2. an environment variable named after the key in upper case;
3. nothing, and the caller prints what is missing.

``tools/local_paths.example.json`` documents the keys. All of them are optional: a checkout
that is only built with Gradle needs none of them.
"""
from __future__ import annotations

import glob
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
CONFIG = os.path.join(HERE, "local_paths.json")

# Keys accepted in local_paths.json / the environment
KEYS = ("java_home", "minecraft_dir", "create_jar", "test_mods", "jars_dir", "afn_jar", "jei_jar")

_config: dict | None = None


def _load() -> dict:
    global _config
    if _config is None:
        _config = {}
        if os.path.isfile(CONFIG):
            try:
                with open(CONFIG, encoding="utf-8") as f:
                    data = json.load(f)
                if isinstance(data, dict):
                    _config = data
            except (OSError, ValueError):
                # A broken file must not stop a build; the error message below explains the format
                _config = {}
    return _config


def value(key: str) -> str | None:
    """Configuration value for one key, or None. A leading ~ is expanded."""
    raw = _load().get(key) or os.environ.get(key.upper())
    return os.path.expanduser(str(raw)) if raw else None


def _tool(name: str) -> str | None:
    """Locate a JDK executable: JAVA_HOME, then ~/jdk/jdk-*/bin, then PATH."""
    home = value("java_home")
    if home:
        for candidate in (name + ".exe", name):
            path = os.path.join(home, "bin", candidate)
            if os.path.isfile(path):
                return path
    pattern = os.path.join(os.path.expanduser("~"), "jdk", "jdk-*", "bin", name + "*")
    for path in sorted(glob.glob(pattern), reverse=True):
        if os.path.isfile(path):
            return path
    from shutil import which
    return which(name)


def javac() -> str | None:
    """Path to javac, or None when no JDK can be found."""
    return _tool("javac")


def java_home() -> str | None:
    """JDK root: the configured value, or derived from javac."""
    explicit = value("java_home")
    if explicit:
        return explicit
    exe = _tool("javac")
    if exe:
        return os.path.dirname(os.path.dirname(exe))
    return None


def javap() -> str | None:
    """Path to javap, used by the self checks that read Create's class files."""
    return _tool("javap")


def test_mods() -> str | None:
    """mods folder of the instance the freshly built jar gets installed into."""
    return value("test_mods")


def minecraft_dir() -> str | None:
    """The .minecraft root, when the layout is known."""
    explicit = value("minecraft_dir")
    if explicit:
        return explicit
    mods = value("test_mods")
    if mods:
        # <instance>/mods -> <instance> -> versions -> .minecraft
        return os.path.dirname(os.path.dirname(os.path.dirname(mods)))
    return None


def create_jar() -> str | None:
    """Create's mod jar, needed to read its models and textures.

    An explicit ``create_jar`` wins. Otherwise the jar is looked up under ``minecraft_dir``:
    the file name carries the Minecraft version and may be prefixed by a localisation tag, so
    the pattern matches ``*create-<version>*.jar`` and skips sources jars.
    """
    explicit = value("create_jar")
    if explicit and os.path.isfile(explicit):
        return explicit
    roots = [r for r in (value("minecraft_dir"), value("test_mods")) if r]
    if value("test_mods"):
        roots.append(os.path.dirname(value("test_mods")))
    for root in roots:
        hits = [p for p in glob.glob(os.path.join(root, "**", "*create-*.jar"), recursive=True)
                if "sources" not in os.path.basename(p).lower()]
        if hits:
            return sorted(hits, key=os.path.getmtime)[-1]
    return explicit


def jars_dir() -> str | None:
    """Folder holding loose copies of create.jar, ponder.jar and flywheel.jar.

    Some self checks run javap against them; ``build_offline.py`` unpacks the jarjar entries
    into ``build/deps`` instead, which does not produce jars.
    """
    return value("jars_dir")


def afn_jar() -> str | None:
    """AFN's mod jar, used only as a compile-time dependency for the channel API.

    AFN is optional at runtime: the channel adapter is loaded by name and falls back to a no-op
    port when the mod is absent. It is needed at build time all the same, for
    ``com.createafn.api.channel`` -- without it the adapter source cannot compile, and the build
    simply leaves that source out (see ``build_offline.py``).

    An explicit ``afn_jar`` wins; otherwise any ``*afn*.jar`` in the test instance's mods folder.
    """
    explicit = value("afn_jar")
    if explicit and os.path.isfile(explicit):
        return explicit
    mods = value("test_mods")
    if mods:
        hits = [p for p in glob.glob(os.path.join(mods, "*afn*.jar"))
                if "sources" not in os.path.basename(p).lower()]
        if hits:
            return sorted(hits, key=os.path.getmtime)[-1]
    return explicit


def jei_jar() -> str | None:
    """JEI's mod jar, used only as a compile-time dependency for the plugin.

    JEI is optional at runtime and the plugin package is left out of the build when this returns
    None -- JEI discovers the plugin by scanning the jar for ``@JeiPlugin``, so a pack without JEI
    never loads the class and never links the API.

    An explicit ``jei_jar`` wins; otherwise any ``*jei*.jar`` in the test instance's mods folder,
    then in any instance under ``minecraft_dir`` (the main pack usually has JEI, the test instance
    often does not).
    """
    explicit = value("jei_jar")
    if explicit and os.path.isfile(explicit):
        return explicit
    search = []
    mods = value("test_mods")
    if mods:
        search.append(mods)
    root = minecraft_dir()
    if root:
        search.append(root)
    for base in search:
        hits = [p for p in glob.glob(os.path.join(base, "**", "*jei*.jar"), recursive=True)
                if "sources" not in os.path.basename(p).lower()]
        if hits:
            # Newest wins: a pack that keeps several versions should build against the one in use
            return sorted(hits, key=os.path.getmtime)[-1]
    return explicit


def describe_missing(key: str) -> str:
    """Message telling the user what to put in local_paths.json."""
    return (f"Cannot resolve '{key}'. Create tools/local_paths.json (git-ignored) with "
            f'"{key}": "..." or set the {key.upper()} environment variable. '
            "See tools/local_paths.example.json.")
