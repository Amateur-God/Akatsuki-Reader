#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# kotlinc-check — offline type check for the renderer submodule (external/webgpuviewer-houri).
#
# WHY THIS EXISTS
#   The renderer is the one part of the WebGPU port that `scripts/kotlinc-check/check.sh` cannot
#   reach: it lives in a git submodule with its own Gradle build, and every file in it imports
#   androidx.webgpu or android.*. The root AGENTS.md forbids Gradle builds unless the programmer
#   asks, so the recovery overlay in renderer/WebGpuRenderer.kt was being edited with ZERO
#   compiler feedback - a renamed v60 API or a dropped parameter would only surface in CI.
#
#   This script closes that gap the same way check.sh does: it drives the Kotlin compiler straight
#   out of the Gradle dependency cache and the local Android SDK, with no network and no Gradle.
#
# WHAT IT CATCHES
#   Syntax errors, JVM declaration clashes, wrong receiver types, wrong parameter lists, unresolved
#   references inside the renderer itself, and - the reason this exists - the v60-vs-overlay API
#   drift that a "the old file was dropped in" port silently introduces.
#
# WHAT IT IS NOT
#   Not a build. No R8, no resource merging, no native build, no Compose runtime. It does not
#   replace `scripts/bugsanitizer/run.sh`; it is the fast first pass.
#
# USAGE
#   scripts/kotlinc-check/check-renderer.sh                    # whole renderer library
#   scripts/kotlinc-check/check-renderer.sh renderer/WebGpuRenderer.kt   # one file (plus deps)
#   scripts/kotlinc-check/check-renderer.sh --run-harness scripts/kotlinc-check/renderer-harness/ImageViewerStateConstructionHarness.kt
# ---------------------------------------------------------------------------
set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
RENDERER_ROOT="$REPO_ROOT/external/webgpuviewer-houri"
LIB_SRC="$RENDERER_ROOT/library/src/main/java"
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"

# shellcheck source=scripts/kotlinc-check/lib/resolve-deps.sh
source "$REPO_ROOT/scripts/kotlinc-check/lib/resolve-deps.sh"

die() { echo "check-renderer: $*" >&2; exit 1; }

RUN_HARNESS=""
if [ "${1:-}" = "--run-harness" ]; then
    RUN_HARNESS="${2:-}"
    [ -n "$RUN_HARNESS" ] || die "--run-harness needs a Kotlin harness path"
    shift 2
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# --- locate one artifact in the Gradle cache --------------------------------
# usage: cache_jar <group>/<artifact> [version-substring-filter]
cache_jar() {
    local coord="$1" filter="${2:-}"
    local dir="$CACHE/$coord"
    [ -d "$dir" ] || return 1
    find "$dir" -name '*.jar' 2>/dev/null \
        | grep -vE -- '-(sources|javadoc)\.jar$' \
        | grep -E "$filter" \
        | sort -V | tail -1
}

# usage: cache_aar_classes <group>/<artifact> [version-substring-filter]
cache_aar_classes() {
    local coord="$1" filter="${2:-}"
    local aar out
    aar=$(find "$CACHE/$coord" -name '*.aar' 2>/dev/null \
          | grep -vE -- '-(sources|javadoc)\.jar$' \
          | grep -E "$filter" \
          | sort -V | tail -1)
    [ -n "$aar" ] || return 1
    out="$OUT/$(echo "$coord" | tr '/' '_').jar"
    rm -rf "$OUT/aar" && mkdir -p "$OUT/aar"
    unzip -o -q "$aar" classes.jar -d "$OUT/aar" 2>/dev/null || return 1
    [ -f "$OUT/aar/classes.jar" ] || return 1
    mv "$OUT/aar/classes.jar" "$out"
    echo "$out"
}

# --- the compiler -----------------------------------------------------------
# The Kotlin compiler and the Compose compiler plugin must be the SAME version: the Compose
# plugin refuses to load against a mismatched compiler. The submodule pins Kotlin 2.4.20; the
# cache may hold a slightly different patch. Any matching pair is fine for a type check.
COMPILER=""
COMPOSE_PLUGIN=""
for version in 2.4.20 2.4.10 2.4.0 2.3.21 2.2.21; do
    c=$(cache_jar "org.jetbrains.kotlin/kotlin-compiler-embeddable" "/$version/")
    p=$(cache_jar "org.jetbrains.kotlin/kotlin-compose-compiler-plugin-embeddable" "/$version/")
    if [ -n "$c" ] && [ -n "$p" ]; then COMPILER="$c"; COMPOSE_PLUGIN="$p"; break; fi
done
[ -n "$COMPILER" ] || die "no kotlin-compiler-embeddable in the Gradle cache at $CACHE"
[ -n "$COMPOSE_PLUGIN" ] || die "no kotlin-compose-compiler-plugin-embeddable in the Gradle cache"

STDLIB=$(cache_jar "org.jetbrains.kotlin/kotlin-stdlib") || die "no kotlin-stdlib"
REFLECT=$(cache_jar "org.jetbrains.kotlin/kotlin-reflect") || die "no kotlin-reflect"
COROUTINES=$(cache_jar "org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm") || die "no kotlinx-coroutines-core-jvm"
COROUTINES_ANDROID=$(cache_jar "org.jetbrains.kotlinx/kotlinx-coroutines-android") || COROUTINES_ANDROID=""
ANNOTATIONS=$(cache_jar "org.jetbrains/annotations") || ANNOTATIONS=""
ANNOTATION_JVM=$(cache_jar "androidx.annotation/annotation-jvm") || ANNOTATION_JVM=""

COMPILER_CP="$COMPILER:$STDLIB:$REFLECT:$COROUTINES:$ANNOTATIONS"

# --- the Android platform ---------------------------------------------------
# android.jar gives the renderer its android.view.Surface, android.util.Log and friends.
ANDROID_JAR=""
for platform in android-37.0 android-36 android-35; do
    for sdk_root in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" /usr/lib/android-sdk /opt/android-sdk; do
        [ -n "$sdk_root" ] || continue
        candidate="$sdk_root/platforms/$platform/android.jar"
        if [ -f "$candidate" ]; then ANDROID_JAR="$candidate"; break 2; fi
    done
done
[ -n "$ANDROID_JAR" ] || die "no android.jar found; set ANDROID_HOME or ANDROID_SDK_ROOT"

# --- dependency classpath ---------------------------------------------------
# The Compose/AndroidX artifacts live in the Gradle *transforms* cache (Gradle unpacked each AAR
# there), not in the module cache, so they are resolved by the helper in lib/resolve-deps.sh.
EXTRA_CP="$ANDROID_JAR:$STDLIB:$COROUTINES"
[ -n "$COROUTINES_ANDROID" ] && EXTRA_CP="$EXTRA_CP:$COROUTINES_ANDROID"
[ -n "$ANNOTATIONS" ] && EXTRA_CP="$EXTRA_CP:$ANNOTATIONS"

ANDROIDX_DEPS=(
    "androidx.annotation/annotation-jvm"
    "androidx.collection/collection"
    "androidx.compose.ui/ui"
    "androidx.compose.ui/ui-graphics"
    "androidx.compose.ui/ui-unit"
    "androidx.compose.ui/ui-geometry"
    "androidx.compose.ui/ui-util"
    "androidx.compose.ui/ui-text"
    "androidx.compose.ui/ui-tooling-preview"
    "androidx.compose.runtime/runtime"
    "androidx.compose.runtime/runtime-saveable"
    "androidx.compose.foundation/foundation"
    "androidx.compose.foundation/foundation-layout"
    "androidx.compose.animation/animation"
    "androidx.compose.animation/animation-core"
    "androidx.activity/activity"
    "androidx.activity/activity-compose"
    "androidx.lifecycle/lifecycle-viewmodel"
    "androidx.lifecycle/lifecycle-runtime"
    "androidx.lifecycle/lifecycle-runtime-compose"
    "androidx.lifecycle/lifecycle-common"
    "androidx.savedstate/savedstate"
    "androidx.window/window"
    "androidx.core/core"
    "androidx.core/core-ktx"
    "androidx.appcompat/appcompat"
    "androidx.viewpager/viewpager"
)
RESOLVED=$(resolve_deps "${ANDROIDX_DEPS[@]}")
EXTRA_CP="$EXTRA_CP:$RESOLVED"

# The webgpu AAR is the one dependency that is still a real .aar in the module cache.
WEBGPU_JAR=$(cache_aar_classes "androidx.webgpu/webgpu") || WEBGPU_JAR=""
[ -n "$WEBGPU_JAR" ] || die "could not resolve androidx.webgpu:webgpu from the Gradle cache"
EXTRA_CP="$EXTRA_CP:$WEBGPU_JAR"

# Constructor harnesses execute the real renderer with MockK confined to platform/GPU boundaries.
# Ordinary checks pay no runtime or dependency cost for this opt-in mode.
HARNESS_CP=""
if [ -n "$RUN_HARNESS" ]; then
    for coord in \
        io.mockk/mockk-jvm \
        io.mockk/mockk-core-jvm \
        io.mockk/mockk-dsl-jvm \
        io.mockk/mockk-agent-jvm \
        io.mockk/mockk-agent-api-jvm \
        net.bytebuddy/byte-buddy \
        net.bytebuddy/byte-buddy-agent \
        org.objenesis/objenesis
    do
        jar=$(cache_jar "$coord") || die "could not resolve $coord for $RUN_HARNESS"
        HARNESS_CP="${HARNESS_CP:+$HARNESS_CP:}$jar"
    done
    HARNESS_CP="$HARNESS_CP:$REFLECT"
fi

# --- sources ----------------------------------------------------------------
if [ "$#" -gt 0 ]; then
    SOURCES=()
    for arg in "$@"; do
        case "$arg" in
            /*) SOURCES+=("$arg") ;;
            *)  SOURCES+=("$LIB_SRC/$arg") ;;
        esac
    done
else
    SOURCES=()
    while IFS= read -r f; do SOURCES+=("$f"); done < <(find "$LIB_SRC" -name '*.kt' | sort)
fi
[ "${#SOURCES[@]}" -gt 0 ] || die "no sources to compile"
if [ -n "$RUN_HARNESS" ]; then
    case "$RUN_HARNESS" in
        /*) SOURCES+=("$RUN_HARNESS") ;;
        *)  SOURCES+=("$REPO_ROOT/$RUN_HARNESS") ;;
    esac
fi

# --- compile ----------------------------------------------------------------
# The Compose compiler plugin is required: ComposePageHost and the viewer state use @Composable
# functions, and without the plugin those functions do not compile at all.
set +e
java -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -nowarn \
    -jvm-target 17 \
    -Xplugin="$COMPOSE_PLUGIN" \
    -P plugin:androidx.compose.compiler.plugins.kotlin:generateFunctionKeyMetaClasses=false \
    -cp "$EXTRA_CP${HARNESS_CP:+:$HARNESS_CP}" \
    -d "$OUT/classes" \
    "${SOURCES[@]}" > "$OUT/build.log" 2>&1
STATUS=$?
set -e

if [ "$STATUS" -ne 0 ]; then
    echo "FAIL — renderer does not compile:"
    grep -E 'error:' "$OUT/build.log" | head -60
    echo
    echo "errors: $(grep -cE 'error:' "$OUT/build.log")"
    cp "$OUT/build.log" /tmp/opencode/check-renderer.log 2>/dev/null || true
    echo "full log: /tmp/opencode/check-renderer.log"
    exit 1
fi

WARNINGS=$(grep -cE 'warning:' "$OUT/build.log" 2>/dev/null || true)
echo "OK — renderer library compiles (${#SOURCES[@]} source file(s), $WARNINGS warning(s))"

if [ -n "$RUN_HARNESS" ]; then
    # Native AndroidX boundaries cannot be intercepted by a desktop mocking agent. Compile the
    # harness-only Java stand-ins after the real sources, then put them first only at runtime.
    RUNTIME_STUBS="$OUT/runtime-stubs"
    mkdir -p "$RUNTIME_STUBS"
    while IFS= read -r stub; do
        javac -cp "$EXTRA_CP" -d "$RUNTIME_STUBS" "$stub" || exit 1
    done < <(find "$REPO_ROOT/scripts/kotlinc-check/stubs/androidx" -name '*.java' 2>/dev/null | sort)

    MAIN_NAME=$(basename "$RUN_HARNESS" .kt)
    java -cp "$RUNTIME_STUBS:$OUT/classes:$RENDERER_ROOT/library/src/main/resources:$EXTRA_CP:$HARNESS_CP" "${MAIN_NAME}Kt"
fi
