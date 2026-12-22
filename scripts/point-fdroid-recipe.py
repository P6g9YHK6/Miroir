#!/usr/bin/env python3
"""Points the F-Droid recipe at a released tag: a build entry for it, and Current* set to it.

    scripts/point-fdroid-recipe.py v3.1

The version, its code and the commit come from the tag itself. Does nothing if the recipe
already has that versionCode. Prints what it did.
"""
import re
import subprocess
import sys

RECIPE = 'metadata/com.miroir.yml'


def git(*args):
    return subprocess.run(['git', *args], check=True, capture_output=True, text=True).stdout.strip()


def gradle_value(text, key):
    # "versionCode 15" in older commits, "versionCode = 15" since AGP 9
    m = re.search(rf'^\s*{key}\s*=?\s*"?([^"\s]+)"?\s*$', text, re.M)
    if not m:
        sys.exit(f'no {key} in app/build.gradle')
    return m.group(1)


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    tag = sys.argv[1]
    commit = git('rev-list', '-n', '1', tag)
    gradle = git('show', f'{commit}:app/build.gradle')
    name, code = gradle_value(gradle, 'versionName'), gradle_value(gradle, 'versionCode')
    if tag != f'v{name}':
        sys.exit(f'{tag} builds {name}, not {tag[1:]}')

    recipe = open(RECIPE).read()
    if re.search(rf'^\s*versionCode: {code}\s*$', recipe, re.M):
        print(f'the recipe already builds versionCode {code}')
        return
    # With editions (Miroir and Miroir Light), F-Droid builds Miroir's
    flavor = 'full' if 'productFlavors' in gradle else 'yes'
    entry = (f"  - versionName: '{name}'\n    versionCode: {code}\n    commit: {commit}\n"
             f"    subdir: app\n    gradle:\n      - {flavor}\n\n")
    if '\nAllowedAPKSigningKeys:' not in recipe:
        sys.exit('no AllowedAPKSigningKeys line to put the build before')
    recipe = recipe.replace('\nAllowedAPKSigningKeys:', '\n' + entry + 'AllowedAPKSigningKeys:', 1)
    recipe = re.sub(r"^CurrentVersion: .*$", f"CurrentVersion: '{name}'", recipe, flags=re.M)
    recipe = re.sub(r'^CurrentVersionCode: .*$', f'CurrentVersionCode: {code}', recipe, flags=re.M)
    open(RECIPE, 'w').write(recipe)
    print(f'the recipe now builds {name} ({code}) from {commit[:7]}')


if __name__ == '__main__':
    main()
