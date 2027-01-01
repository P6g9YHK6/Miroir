#!/usr/bin/env bash
# Checks the release bookkeeping that the build itself doesn't: store text
# limits, a changelog for the current versionCode, an F-Droid recipe that
# points at a real version bump, and (on a v* tag) a tag that matches the
# version and is already on origin/main.
#
#   scripts/check-release.sh [tag]
#
# Needs the full history (fetch-depth: 0). The tag defaults to the one CI
# was triggered by, if any.
set -euo pipefail

TAG=${1:-}
if [[ -z "$TAG" && "${GITHUB_REF:-}" == refs/tags/v* ]]; then
    TAG=${GITHUB_REF#refs/tags/}
fi

# Everything below reads the working tree, so it has to be the tagged commit
if [[ -n "$TAG" ]] && git rev-parse -q --verify "$TAG^{commit}" >/dev/null \
        && [[ "$(git rev-parse HEAD)" != "$(git rev-parse "$TAG^{commit}")" ]]; then
    echo "FAIL: $TAG is not checked out; run this from it (git checkout $TAG)" >&2
    exit 1
fi

STORE=fastlane/metadata/android/en-US
RECIPE=metadata/com.miroir.yml
errors=0

fail() { echo "FAIL: $*" >&2; errors=$((errors + 1)); }
pass() { echo "ok   $*"; }

# Characters, not bytes (the bullets are multi-byte), ignoring the trailing newline
chars() { printf '%s' "$(cat "$1")" | wc -m; }

# "versionCode 15" in older commits, "versionCode = 15" since AGP 9
gradle_value() { sed -n "s/^ *$1 *=\{0,1\} *\"\{0,1\}\([^\"]*\)\"\{0,1\} *$/\1/p" | head -1; }

version_code=$(gradle_value versionCode < app/build.gradle)
version_name=$(gradle_value versionName < app/build.gradle)
echo "app/build.gradle: $version_name ($version_code)"

# Store listing limits F-Droid enforces
check_len() {
    local file=$1 max=$2 n
    n=$(chars "$file")
    if (( n > max )); then fail "$file is $n characters, limit is $max"; else pass "$file ($n/$max)"; fi
}
check_len "$STORE/title.txt" 50
# Every translated listing has the same limits
for dir in "${STORE%/*}"/*/; do
    dir=${dir%/}
    check_len "$dir/short_description.txt" 80
    check_len "$dir/full_description.txt" 4000
done
for f in "$STORE"/changelogs/*.txt; do check_len "$f" 500; done

if [[ -f "$STORE/changelogs/$version_code.txt" ]]; then
    pass "changelog exists for versionCode $version_code"
else
    fail "no $STORE/changelogs/$version_code.txt for versionCode $version_code"
fi

# F-Droid recipe: the last build entry must point at a commit whose
# build.gradle really has that version, and Current* must agree with it
recipe_value() { sed -n "s/^[ -]*$1: '\{0,1\}\([^']*\)'\{0,1\} *$/\1/p" "$RECIPE" | tail -1; }
r_name=$(recipe_value versionName)
r_code=$(recipe_value versionCode)
r_commit=$(recipe_value commit)
r_cur_name=$(recipe_value CurrentVersion)
r_cur_code=$(recipe_value CurrentVersionCode)

[[ "$r_cur_name" == "$r_name" && "$r_cur_code" == "$r_code" ]] \
    && pass "recipe CurrentVersion matches its last build ($r_name, $r_code)" \
    || fail "recipe CurrentVersion $r_cur_name ($r_cur_code) doesn't match its last build $r_name ($r_code)"

if ! git cat-file -e "$r_commit^{commit}" 2>/dev/null; then
    fail "recipe commit $r_commit doesn't exist"
elif ! git merge-base --is-ancestor "$r_commit" HEAD; then
    fail "recipe commit $r_commit isn't in this branch's history"
else
    at_commit=$(git show "$r_commit:app/build.gradle")
    c_code=$(gradle_value versionCode <<< "$at_commit")
    c_name=$(gradle_value versionName <<< "$at_commit")
    [[ "$c_name" == "$r_name" && "$c_code" == "$r_code" ]] \
        && pass "recipe commit ${r_commit:0:7} builds $r_name ($r_code)" \
        || fail "recipe says $r_name ($r_code) but ${r_commit:0:7} builds $c_name ($c_code)"
    # Only a warning on branches: main can land a moment before its tag does
    if [[ -n "$(git tag --points-at "$r_commit" "v$r_name")" ]]; then
        pass "recipe commit is tagged v$r_name"
    elif [[ -n "$TAG" && "$r_name" == "$version_name" ]]; then
        # The tagged commit's own recipe already names this release, at another commit
        fail "this commit's recipe already names $r_name at ${r_commit:0:7}: tag that commit," \
            "or tag one whose recipe still names the previous release"
    elif [[ -n "$TAG" ]]; then
        fail "recipe commit ${r_commit:0:7} isn't tagged v$r_name"
    elif ! git diff --quiet "$r_commit" HEAD -- app; then
        # A fix after the recipe commit wouldn't ship: F-Droid builds that commit
        fail "app/ changed after ${r_commit:0:7}, which the recipe names for the untagged $r_name:" \
            "point the recipe at the commit that should ship before tagging"
    else
        echo "::warning::recipe commit ${r_commit:0:7} isn't tagged v$r_name yet"
    fi
    # With Miroir Light next to it, gradle has two editions: F-Droid must build the full one,
    # or its APK won't match the release's app-release.apk
    r_gradle=$(awk '/^ *gradle:/ { getline; v = $0 } END { print v }' "$RECIPE" | sed 's/^[ -]*//; s/ *$//')
    if grep -q 'productFlavors' <<< "$at_commit"; then
        [[ "$r_gradle" == full ]] \
            && pass "recipe builds the full edition" \
            || fail "recipe's last build has gradle: $r_gradle, but ${r_commit:0:7} has editions: use gradle: [full]"
    fi
fi

(( r_code <= version_code )) \
    || fail "recipe versionCode $r_code is ahead of build.gradle $version_code"

if [[ -n "$TAG" ]]; then
    [[ "$TAG" == "v$version_name" ]] \
        && pass "tag $TAG matches versionName" \
        || fail "tag $TAG doesn't match versionName $version_name"

    # Catches a tag pushed while main was rejected or behind. A fix release of an older version
    # comes from its release-X.Y branch instead
    git fetch -q origin main '+refs/heads/release-*:refs/remotes/origin/release-*'
    on=""
    for b in origin/main $(git for-each-ref --format='%(refname:short)' 'refs/remotes/origin/release-*'); do
        git merge-base --is-ancestor HEAD "$b" && { on=$b; break; }
    done
    [[ -n "$on" ]] \
        && pass "tagged commit is on $on" \
        || fail "tagged commit isn't on origin/main or a release branch, push it first (or rebase and retag)"

    # versionCode must go up from the previous release
    prev=$(git describe --tags --abbrev=0 --match 'v*' --exclude "$TAG" HEAD 2>/dev/null || true)
    if [[ -n "$prev" ]]; then
        prev_code=$(git show "$prev:app/build.gradle" | gradle_value versionCode)
        (( version_code > prev_code )) \
            && pass "versionCode $version_code is above $prev ($prev_code)" \
            || fail "versionCode $version_code isn't above $prev ($prev_code)"
    fi
fi

if (( errors > 0 )); then
    echo "$errors release check(s) failed" >&2
    exit 1
fi
