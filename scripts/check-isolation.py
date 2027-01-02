#!/usr/bin/env python3
"""Fails when code reaches into a module it should only know through core.

    scripts/check-isolation.py

- app/src/main, app/src/debug and core never name a module's classes: they find modules through
  core's interfaces (Modules.of, Modules.first).
- A module or plugin names only its own package, core, and the modules its build.gradle depends on.

app/src/full and app/src/light are not checked: each flavor's AppModules lists the modules it is
built from, and the full flavor keeps the remote control's glue (ControlSetupActivity,
PairingService, AccessibilityInput) because it uses the app's layouts and strings, and Android
remembers the accessibility service by its com.miroir name.
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# (file, package) pairs allowed anyway, each with its reason
ALLOW = {
    # Debug-only test screen: draws the diagnostics module's pattern for the device tests
    ('app/src/debug/java/com/miroir/TestPattern.java', 'com.miroir.diagnostics'),
}
REF = re.compile(r'\b(com\.miroir\.(?:[a-z0-9_]+\.)*[a-z0-9_]+)\.(?:[A-Z*]|class\b)')


def projects():
    """Gradle path -> (folder, package) for every module, plugin and the plugin host."""
    out = {':plugins:tool': ('plugins/tool', 'com.miroir.plugintool')}
    for group in ('modules', 'plugins', '.'):
        base = os.path.join(ROOT, group)
        for name in sorted(os.listdir(base)):
            gradle = os.path.join(base, name, 'build.gradle')
            if group == '.' and name != 'pluginhost' or not os.path.isfile(gradle):
                continue
            m = re.search(r"namespace\s*=\s*'([\w.]+)'", open(gradle, encoding='utf-8').read())
            if m:
                path = ':' + name if group == '.' else ':%s:%s' % (group, name)
                out[path] = (os.path.relpath(os.path.join(base, name), ROOT), m.group(1))
    return out


def owner(pkg, packages):
    """The module package that pkg lies in, if any."""
    best = None
    for p in packages:
        if (pkg == p or pkg.startswith(p + '.')) and (best is None or len(p) > len(best)):
            best = p
    return best


def sources(folder):
    for d, _, files in os.walk(os.path.join(ROOT, folder)):
        for f in files:
            if f.endswith(('.java', '.kt', '.xml')):
                yield os.path.relpath(os.path.join(d, f), ROOT)


def refs(path):
    with open(os.path.join(ROOT, path), encoding='utf-8') as f:
        for n, line in enumerate(f, 1):
            for m in REF.finditer(line):
                yield n, m.group(1)


def main():
    mods = projects()
    packages = {pkg for _, pkg in mods.values()}
    problems = []

    def check(folder, allowed):
        for path in sources(folder):
            for n, ref in refs(path):
                pkg = owner(ref, packages)
                if pkg and pkg not in allowed and (path, pkg) not in ALLOW:
                    problems.append('%s:%d names %s' % (path, n, ref))

    for folder in ('app/src/main', 'app/src/debug', 'core/src/main'):
        check(folder, set())
    for path, (folder, pkg) in sorted(mods.items()):
        text = open(os.path.join(ROOT, folder, 'build.gradle'), encoding='utf-8').read()
        deps = {mods[d][1] for d in re.findall(r"project\('(:[\w:]+)'\)", text) if d in mods}
        check(os.path.join(folder, 'src', 'main'), {pkg} | deps)
        check(os.path.join(folder, 'src', 'test'), {pkg} | deps)

    for p in problems:
        print('FAIL ' + p)
    print('Isolation: %d modules, %d problems' % (len(mods), len(problems)))
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
