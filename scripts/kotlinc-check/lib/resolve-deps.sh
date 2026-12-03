#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# kotlinc-check — resolve AndroidX/Android dependency jars for the renderer type check.
#
# WHY THE TRANSFORMS CACHE
#   The Gradle *module* cache only holds the POMs for the Compose artifacts in this project; the
#   real jars live in the *transforms* cache, where Gradle unpacked each AAR. The webgpu AAR is the
#   exception - its .aar is still in the module cache.
#
#   This helper prints one classes.jar path per requested artifact, choosing the highest cached
#   version of each. It is sourced by check-renderer.sh; it is not a standalone entry point.
#
# MATCHING
#   The transformed directory is named "<artifact>" (versionless builds), "<artifact>-<version>"
#   (versioned builds) or "<artifact>-release" (release variants). The match is ANCHORED on purpose:
#   a glob like "ui*" also matches "ui-unit" and "ui-text", which silently puts the wrong artifact
#   on the classpath.
#
# USAGE
#   source scripts/kotlinc-check/lib/resolve-deps.sh
#   resolve_dep androidx.compose.ui/ui      # -> /path/to/classes.jar
#   resolve_deps androidx.compose.ui/ui androidx.compose.runtime/runtime ...
# ---------------------------------------------------------------------------

# The transforms roots to scan, newest Gradle first.
_transform_roots() {
    local base="${GRADLE_USER_HOME:-$HOME/.gradle}/caches"
    local d
    for d in "$base"/*/transforms; do
        [ -d "$d" ] && echo "$d"
    done | sort -V -r
}

# _version_rank <artifact> <transformed-dir-name>
# Prints a sortable rank for the candidate, or nothing when the name does not belong to the
# artifact. Exact names rank highest, then versioned builds, then release variants.
_version_rank() {
    local artifact="$1" name="$2"
    if [ "$name" = "$artifact" ]; then
        echo "9999"
    elif [ "${name#"$artifact"-}" != "$name" ]; then
        local suffix="${name#"$artifact"-}"
        case "$suffix" in
            [0-9]*) echo "$suffix" ;;
            release) echo "0-release" ;;
            *) : ;;
        esac
    fi
}

# resolve_dep <group>/<artifact>
# Prints the classes.jar for the artifact, or nothing when it is not cached.
#
# Several transform directories can share one artifact name: Compose publishes a KMP "metadata"
# module next to the real Android one, and the metadata AAR transforms into a directory with the
# SAME name but a near-empty classes.jar. Picking by name alone therefore lands on a stub that has
# no classes at all - the symptom is "unresolved reference 'compose'" for every Compose import.
# Size is the tie-break: the real artifact is the one with the classes in it.
resolve_dep() {
    local coord="$1"
    local artifact="${coord##*/}"
    local root best="" best_ver="" best_size=-1 jar transformed name rank size

    while IFS= read -r root; do
        while IFS= read -r transformed; do
            jar="$transformed/jars/classes.jar"
            [ -f "$jar" ] || continue
            name="$(basename "$transformed")"
            rank="$(_version_rank "$artifact" "$name")"
            [ -n "$rank" ] || continue
            size=$(stat -c%s "$jar" 2>/dev/null || echo 0)
            if [ -z "$best" ]; then
                best="$jar"; best_ver="$rank"; best_size="$size"; continue
            fi
            local higher
            higher=$(printf '%s\n%s\n' "$best_ver" "$rank" | sort -V | tail -1)
            if [ "$higher" = "$rank" ] && [ "$higher" != "$best_ver" ]; then
                best="$jar"; best_ver="$rank"; best_size="$size"
            elif [ "$rank" = "$best_ver" ] && [ "$size" -gt "$best_size" ]; then
                best="$jar"; best_size="$size"
            fi
        done < <(find "$root" -mindepth 3 -maxdepth 3 -type d \( -name "$artifact" -o -name "$artifact-*" \) 2>/dev/null)
    done < <(_transform_roots)

    # Not an AAR in the transforms cache? Fall back to a plain jar in the module cache.
    if [ -z "$best" ]; then
        best=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/$coord" \
            -name '*.jar' 2>/dev/null \
            | grep -vE -- '-(sources|javadoc)\.jar$' \
            | sort -V | tail -1)
    fi

    [ -n "$best" ] && echo "$best"
}

# resolve_deps <group>/<artifact>...
# Prints a colon-separated classpath of every artifact it could resolve.
resolve_deps() {
    local out="" coord jar
    for coord in "$@"; do
        jar=$(resolve_dep "$coord")
        [ -n "$jar" ] && out="$out:$jar"
    done
    echo "${out#:}"
}
