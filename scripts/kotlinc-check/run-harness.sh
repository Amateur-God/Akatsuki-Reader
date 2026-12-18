#!/usr/bin/env bash
# Runs the pure-JVM assertion harnesses in ./harness against real project sources.
#
# Separate from check.sh: check.sh answers "does this compile", this answers "does it compute the
# right thing". Pure logic only - anything needing the Android SDK or a native library is out of
# scope here, and belongs in a Gradle unit test instead.
#
# USAGE
#   scripts/kotlinc-check/run-harness.sh            # all harnesses
#   scripts/kotlinc-check/run-harness.sh path        # only the one whose file matches "path"
set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HARNESS_DIR="$REPO_ROOT/scripts/kotlinc-check/harness"
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"

die() { echo "run-harness: $*" >&2; exit 1; }

find_jar() {
    local jar
    local root="$CACHE/$1/$2"
    # A named version keeps the compiler and its stdlib on the same release: the cache can hold
    # several Kotlin versions, and mixing a newer stdlib with an older compiler breaks resolution.
    [ -n "${3:-}" ] && root="$root/$3"
    # Exclude -sources and -javadoc: sort -V can put the javadoc jar last, and codegen then
    # crashes with NoClassDefFoundError for org.jetbrains.annotations.NotNull.
    jar=$(find "$root" -name '*.jar' 2>/dev/null | grep -vE -- '-(sources|javadoc)\.jar$' | sort -V | tail -1)
    [ -n "$jar" ] || die "could not find $1:$2${3:+:$3} in the Gradle cache"
    echo "$jar"
}

KOTLIN_VERSION=${KOTLIN_VERSION:-$(ls "$CACHE/org.jetbrains.kotlin/kotlin-compiler-embeddable" 2>/dev/null | sort -V | tail -1)}
COMPILER=$(find_jar org.jetbrains.kotlin kotlin-compiler-embeddable "$KOTLIN_VERSION")
STDLIB=$(find_jar org.jetbrains.kotlin kotlin-stdlib "$KOTLIN_VERSION")
REFLECT=$(find_jar org.jetbrains.kotlin kotlin-reflect)
COROUTINES=$(find_jar org.jetbrains.kotlinx kotlinx-coroutines-core-jvm)
ANNOTATIONS=$(find_jar org.jetbrains annotations)
COMPILER_CP="$COMPILER:$STDLIB:$REFLECT:$COROUTINES:$ANNOTATIONS"

FILTER="${1:-}"
MATCHED=0
FAILED=0
RAN=0

# Unlike the pure harnesses below, this preflight walks the Android app overlay's project-local
# imports and their transitive source closure. It catches deleted helpers/support files without
# pretending to type-check Android or Compose; a real Gradle build remains authoritative.
PYTHONDONTWRITEBYTECODE=1 python3 "$REPO_ROOT/scripts/kotlinc-check/check_app_overlay.py" || \
    die "strict app-overlay import/dependency-closure check failed"

for MAIN in "$HARNESS_DIR"/*Harness.kt; do
    [ -e "$MAIN" ] || continue
    NAME=$(basename "$MAIN" .kt)
    if [ -n "$FILTER" ] && [[ "$NAME" != *"$FILTER"* ]]; then continue; fi
    MATCHED=$((MATCHED + 1))

    # Project sources the harnesses link against. Every one of these files is deliberately free of
    # Android imports so it compiles and runs on a plain JVM.
    SOURCES=()
    while IFS= read -r f; do SOURCES+=("$f"); done < <(
        find "$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive" \
             "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/novel" \
             -name 'EpubPaths.kt' -o -name 'EpubBook.kt' \
             -o -name 'EpubFootnotes.kt' \
             -o -name 'NovelTypography.kt' -o -name 'NovelTypographyCss.kt' -o -name 'NovelProgress.kt' \
             -o -name 'NovelBuiltinFonts.kt' \
             -o -name 'NovelDocument.kt' -o -name 'NovelScrollBridge.kt' \
             -o -name 'NovelNavigation.kt' -o -name 'NovelReaderTheme.kt' -o -name 'NovelBaseUrl.kt' -o -name 'NovelMarkup.kt' \
             -o -name 'NovelContinuous.kt' -o -name 'NovelInline.kt' -o -name 'NovelInlineCache.kt' \
             -o -name 'NovelPageLayout.kt' -o -name 'PageTurnAnimation.kt' \
             -o -name 'NovelTurnPolicy.kt' -o -name 'NovelPageGeometry.kt' \
             -o -name 'NovelPlainText.kt' -o -name 'NovelStatusLine.kt' -o -name 'NovelChapterPage.kt' \
             -o -name 'NovelAutoScroll.kt' \
        2>/dev/null | sort -u
    )
    # EpubDoctype carries the XXE defence that EpubXmlReader applies, and EpubArchiveUrls is the URL
    # space two libraries now share. Both live in their own files precisely so they can be compiled
    # here directly rather than stubbed: a stub would be a *copy*, and a test that asserts the copy
    # proves nothing about the thing that runs.
    SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubDoctype.kt")
    SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubArchiveUrls.kt")
    # EpubMimeSniff is the second half of the resource-type answer: the extension table covers what a
    # publisher named correctly, and this covers the rest. Compiled directly, same reasoning as above.
    SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubMimeSniff.kt")
    # EpubMarkup is the pure half of the book pipeline: text stripping, image stripping and the search
    # that runs over them. Deliberately its own file with no archive dependency, so it can be compiled
    # here directly. EpubTextSource cannot be - it needs EpubReader, and therefore the whole archive
    # chain - which is exactly why these transforms were split out of it.
    SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubMarkup.kt")
    # LocalBookFolder is pure string handling on a name that is about to become a path segment, which
    # is exactly the kind of rule that is cheap to assert and expensive to discover on a device.
    SOURCES+=("$REPO_ROOT/source-local/src/commonMain/kotlin/tachiyomi/source/local/io/LocalBookFolder.kt")
    # ChapterCacheRetention is the pure math behind the chapter cache's sliding expiry and the
    # discovery screen's countdown. No Android imports, compiled directly for the same reason as
    # EpubDoctype above.
    SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/cache/ChapterCacheRetention.kt")
    # SyncDeltaLogic is pure (no Android / backup models); the SyncDelta harness pins the v2
    # delta contract and the chapter tombstone key format. Drop the novel/EPUB sources this
    # harness does not need — compiling them alongside can crash kotlinc without an `error:`
    # line, which the filter below would treat as success.
    if [ "$NAME" = "SyncDeltaHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/sync/SyncDeltaLogic.kt")
    fi
    if [ "$NAME" = "SyncWorkHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/sync/SyncWorkRunner.kt")
    fi
    # LibraryUpdateScheduler is the Android-free half of LibraryUpdateJob: source groups are the unit
    # of parallelism, and the real scheduler is linked here so the Cloudflare regression stays pinned.
    if [ "$NAME" = "LibraryUpdateHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/library/LibraryUpdateScheduler.kt")
    fi
    # UpdateTimings is the Android-free accumulator behind the per-source update report
    # (issue #181): its arithmetic and concurrent recording are asserted directly.
    if [ "$NAME" = "LibraryUpdateTimingsHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/library/LibraryUpdateTimings.kt")
    fi
    # Issue #174: the rule that decides whether a library badge may resolve a source yet. It is
    # the only thing left waiting for the extension scan, so it is pinned here: resolving early
    # draws the "not installed" warning, and waiting held the whole library behind the skeleton.
    if [ "$NAME" = "LibraryBadgeSourceHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/library/LibraryBadgeSourcePolicy.kt")
    fi
    # Custom shortcut artwork precedence is pure policy, so its real source runs without Android too.
    if [ "$NAME" = "CustomShortcutIconSourceHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/personalization/CustomShortcutIconSource.kt")
    fi
    # Navigation overlay visibility is the view's real Android-free decision policy.
    if [ "$NAME" = "NavigationOverlayHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/NavigationOverlayPolicy.kt")
    fi
    # MTL's paged-only gate and automatic reader-mode interaction are pure reader policy.
    if [ "$NAME" = "ReaderTranslationPolicyHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ReaderTranslationPolicy.kt")
    fi
    # Issue #168: the rule that recognises a long strip from the page's own proportions, and the
    # order the reader trusts its evidence in. The reader used to ask the entry's tags whether a
    # series was a strip, and every strip that no tag mentions opened in the paged reader. The rule
    # is pure - no Android import - so it can be asserted here rather than only on a device. The
    # translation gate it consults is pure too, and is linked alongside it.
    if [ "$NAME" = "AutoWebtoonPolicyHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/AutoWebtoonPolicy.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ReaderTranslationPolicy.kt"
        )
    fi
    # Issue #171: the webp encoder has to keep the API 30 constant out of the code path that runs
    # on older releases, where naming it raises a NoSuchFieldError - an Error, not an Exception.
    # The offline Bitmap stub raises the same error, so the branch can be asserted here.
    if [ "$NAME" = "WebpEncoderHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/util/system/WebpEncoder.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/android/graphics/GraphicsStub.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/android/os/Build.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/androidx/annotation/RequiresApi.kt"
        )
    fi
    # Local EPUB chapter ordering is pure metadata policy; production supplies natural comparison.
    if [ "$NAME" = "LocalChapterSortHarness" ]; then
        SOURCES=("$REPO_ROOT/source-local/src/commonMain/kotlin/tachiyomi/source/local/metadata/LocalChapterSort.kt")
    fi
    # Per-manga backup flags are rebound to the restored database id through one pure seam.
    if [ "$NAME" = "PerMangaSettingsHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/restore/restorers/PerMangaSettingsRestorer.kt")
    fi
    # Local download deletion resolves the path stored in the chapter, not only a title-derived one.
    if [ "$NAME" = "LocalChapterDirHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/download/LocalChapterDirNames.kt")
    fi
    # EH favorite slots map onto top-level categories only, never their nested children.
    if [ "$NAME" = "FavoriteCategoryPolicyHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/app/src/main/java/exh/favorites/FavoriteCategoryPolicy.kt"
            "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/category/model/Category.kt"
        )
    fi
    # The Cloudflare popup keeps unresolved page content hidden; only the captcha is shown.
    if [ "$NAME" = "CloudflareChallengePopupPolicyHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/webview/CloudflareChallengePopupPolicy.kt")
    fi
    # Issue #185: the policy that decides when a challenge opens a popup, when a host that was
    # just challenged is left alone, and when the challenge page solves itself. The registry is
    # pure apart from OkHttp's URL parser, so the real code runs here.
    if [ "$NAME" = "CloudflareChallengeHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareChallenge.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareChallengeThrottle.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareChallengePageSignal.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareWidgetBounds.kt"
        )
    fi
    # Issues #121/#181: a challenged request reuses a clearance another request stored instead of
    # deleting it and opening a second challenge for the same site. Pure string and policy code.
    if [ "$NAME" = "CloudflareClearanceHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareClearance.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareChallenge.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareChallengeThrottle.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareChallengePageSignal.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareWidgetBounds.kt"
        )
    fi
    # Issue #73: the Google Drive OAuth redirect a build asks for, and the scheme the manifest
    # answers on. The build logic is plain Kotlin with no Gradle types, so the real file runs here.
    if [ "$NAME" = "GoogleDriveOAuthHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/buildSrc/src/main/kotlin/mihon/buildlogic/GoogleDriveOAuth.kt"
        )
    fi
    # E-Hentai profile recreation removes both current and legacy app-owned names.
    if [ "$NAME" = "EHProfileNameHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/exh/uconfig/EHProfileName.kt")
    fi
    # EhTagTranslation Markdown parsing is pure and feeds the display-only tag translation store.
    if [ "$NAME" = "EhTagTranslationHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/exh/eh/EhTagTranslationParser.kt")
    fi

    # The OPF metadata harness drives the real pull parser — kxml2, the library Android ships
    # behind `Xml.newPullParser` — so `EpubXmlReader`/`EpubOpfParser`/`EpubTocParser` can run on a
    # plain JVM. `OpfPlatformParser` stands in for `android.util.Xml` inside this harness only; the
    # offline stub in ../stubs throws and is never compiled here. The parser jar is needed both
    # when compiling (the org.xmlpull interfaces) and at runtime.
    OPF_SOURCES=()
    KXML_CP=""
    if [ "$NAME" = "OpfMetadataHarness" ]; then
        OPF_SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubXmlReader.kt")
        OPF_SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubOpfParser.kt")
        OPF_SOURCES+=("$REPO_ROOT/core/archive/src/main/kotlin/mihon/core/archive/EpubTocParser.kt")
        OPF_SOURCES+=("$HARNESS_DIR/OpfPlatformParser.kt")
        KXML_CP=":$(find_jar net.sf.kxml kxml2)"
    fi
    # The decode-queue harness compiles the generic PriorityDecodeQueue itself - one pure file,
    # no Android imports, which is exactly why the class is generic on its element type. The
    # ordering algorithm (binary insert, LIFO/FIFO ties, identity dedup) is asserted against
    # the thing that runs rather than a copy of it.
    if [ "$NAME" = "DecodeQueueHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/PriorityDecodeQueue.kt")
    fi
    # Continuous render demand must not restart its linked-page navigation for every relative index.
    if [ "$NAME" = "ContinuousPageFetchHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/RelativePageWalk.kt")
    fi
    # Issues #144/#150: execute the real paged WebGPU tap and chapter-edge navigation path.
    if [ "$NAME" = "WebGpuTapNavigationHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ViewerNavigation.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ViewerNavigationDirection.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/navigation/LNavigation.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/navigation/RightAndLeftNavigation.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/util/lang/RectFExtensions.kt"
        )
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/scripts/kotlinc-check/harness/issue144" -name '*.kt' 2>/dev/null | sort -u
        )
    fi
    # Issue #142: execute the real continuous-viewer chapter-progress path on a plain JVM.
    if [ "$NAME" = "ContinuousChapterProgressHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewerContinuous.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuContinuousProgress.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuPageEntrySetting.kt"
            "$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/PageEntryMotion.kt"
        )
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/scripts/kotlinc-check/harness/issue142" -name '*.kt' 2>/dev/null | sort -u
        )
    fi
    # Corrupt cached pages get one source requery, and split pages must evict both cache keys.
    if [ "$NAME" = "SourceRequeryHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/loader/SourceRequeryPolicy.kt")
    fi
    if [ "$NAME" = "LoadingPolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuLoadingPolicy.kt")
    fi
    if [ "$NAME" = "DecodeBytePolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuDecodeBytePolicy.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuImageValidation.kt")
    fi
    # The cache switch is the live PowerVR rule retained from the fork. It is a pure renderer file.
    if [ "$NAME" = "TileCachePolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/TileCachePolicy.kt")
    fi
    # Cache-free quality and the continuous pass/pipeline attachment contract are pure policies.
    if [ "$NAME" = "ImageMipPolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/ImageMipPolicy.kt")
    fi
    if [ "$NAME" = "ContinuousRenderPassHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ContinuousRenderPassPolicy.kt")
    fi
    # Fine-grained resume anchors, final-save coalescing and continuous zoom policy.
    if [ "$NAME" = "WebGpuRestoreHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuRestorePolicy.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/ReadingPositionSaveGate.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuContinuousPolicy.kt")
    fi
    # The shared scalar-filter base packs the same leading floats and zero padding as its four callers.
    if [ "$NAME" = "FilterUniform16Harness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/filter/FilterUniform16Packing.kt")
    fi
    # Continuous zoom 1 uses content width rather than destination width; test the real formula.
    if [ "$NAME" = "ContinuousScaleHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/ContinuousPageScale.kt")
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ContinuousPageWalk.kt")
    fi
    # The continuous page walk must wait at an unmeasured page instead of skipping through chapters.
    if [ "$NAME" = "ContinuousPageWalkHarness" ] || [ "$NAME" = "ContinuousAnchorHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ContinuousPageWalk.kt")
    fi
    # Mixed cached/fast continuous pages must share one exact boundary at fractional camera positions.
    if [ "$NAME" = "ContinuousPageSeamHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ContinuousPageGeometry.kt")
    fi
    # Loading progress is live content: hold-until-final may hold fast frames, never loading updates.
    if [ "$NAME" = "HoldUntilFinalHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/HoldUntilFinalPolicy.kt")
    fi
    # Surface teardown is detach-first and once per lifecycle, with no idle render-loop drain.
    if [ "$NAME" = "SurfaceTeardownHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/SurfaceTeardownPolicy.kt")
    fi
    # The readback gate: a diagnostic must never be the operation that costs the session its
    # device. PowerVR's transfer engine does exactly that (2026-11-28 M8_4G dump).
    if [ "$NAME" = "RenderProbePolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/RenderProbePolicy.kt")
        SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/TileCachePolicy.kt")
    fi
    # The highlights model is pure but carries the framework's `@JavascriptInterface` marker on
    # its bridge; the harness gets the one-line stub rather than dragging Android in.
    if [ "$NAME" = "PlainTextHarness" ]; then
        SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/android/webkit/JavascriptInterface.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/novel/NovelHighlights.kt")
    fi
    # Only TextSearchHit: it is a plain data class with no serialization plugin and no SChapter, which
    # is what lets an offline check assert on a hit at all.
    SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/text/TextSearchHit.kt")
    # NovelNavigation models the contents/search results, so it needs the two extension-API models it
    # is built from. Both are plain data classes: no serialization plugin, no Android, no native.
    # TextSearchHit deliberately lives in its own file rather than beside TextSearchSource - the
    # interface imports SChapter, which would drag the serialization plugin into every offline check
    # that wants to assert on a search hit.
    while IFS= read -r f; do SOURCES+=("$f"); done < <(
        find "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source" \
             -name 'TocEntry.kt' -o -name 'TextSearchHit.kt' \
        2>/dev/null | sort -u
    )
    if [ "$NAME" = "DownloadSourceDirAssignmentHarness" ]; then
        SOURCES=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/download/DownloadSourceDirAssignment.kt")
    fi
    if [ "$NAME" = "DownloadChapterDirSelectionHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/download/DownloadChapterDirSelection.kt")
        SOURCES+=("$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/DownloadScratch.kt")
    fi
    if [ "$NAME" = "NovelTouchDispatchHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/novel/NovelTouchDispatch.kt")
    fi
    if [ "$NAME" = "SequelPrequelLibraryMatchingHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/manga/SequelPrequelLibraryMatching.kt")
    fi
    SOURCES+=("$MAIN")

    # Download batching packs measured pages into stitched runs bounded by the native limits and
    # splits them back at exact native-scale offsets. Both files are pure - no Android import - so
    # the planner the app runs is the one asserted here.
    if [ "$NAME" = "UpscaleBatchPlannerHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/BatchPlanner.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/BatchGeometry.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/DownloadResume.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/DownloadScratch.kt"
        )
    fi

    # The MTL spine harness compiles the mtl.* spine and needs kotlinx-coroutines on both
    # the compile and runtime classpaths — the spine's scheduler, lanes and flows are
    # coroutine-native, and runBlocking drives the suspend scenarios.
    # mtl/provider/** is excluded: those files need okhttp + serialization-json and are
    # covered by check.sh, not by this run-only harness.
    # BitmapPageImage (mtl/core) touches android.graphics.Bitmap, so the graphics stub rides
    # along — compiled but never instantiated; the harness scenarios use their own fake images.
    MTL_CP=""
    if [ "$NAME" = "MtlSpineHarness" ]; then
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/mtl-spine/src/main/kotlin/mtl" -name '*.kt' -not -path '*/provider/*' 2>/dev/null | sort -u
            find "$REPO_ROOT/scripts/kotlinc-check/stubs/android/graphics" -name '*.kt' 2>/dev/null
            echo "$REPO_ROOT/scripts/kotlinc-check/stubs/android/os/Build.kt"
        )
        MTL_CP=":$COROUTINES"
    fi

    # The upscaling spine harness compiles the pure half of upscale.* — identity hashing, the
    # policy planner, the status hub — and drives its suspend scenarios with runBlocking.
    # Those four dirs import nothing outside kotlinx/java/upscale, so no stubs ride along.
    # native/** is excluded (JNI, Bitmap, probe), as are the store/sched files that need Android
    # types; those are covered by check.sh.
    UPSCALE_CP=""
    if [ "$NAME" = "UpscaleSpineHarness" ] || [ "$NAME" = "UpscaleContinuousPathHarness" ]; then
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/upscale/src/main/kotlin/upscale/core" \
                 "$REPO_ROOT/upscale/src/main/kotlin/upscale/identity" \
                 "$REPO_ROOT/upscale/src/main/kotlin/upscale/policy" \
                 "$REPO_ROOT/upscale/src/main/kotlin/upscale/status" \
                 -name '*.kt' 2>/dev/null | sort -u
        )
        UPSCALE_CP=":$COROUTINES"
    fi
    # Download-time upscaling drives the real controller and disk cache. Only the Android/native
    # boundaries are stubbed; the cache-first decision and its ReaderKind.DOWNLOAD bypass stay real.
    if [ "$NAME" = "UpscaleDownloadCacheHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/UpscaleController.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/UpscaleConfigSource.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/sched/PrefetchScheduler.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/store/UpscalePageCache.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/BatchPlanner.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/BatchGeometry.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/batch/DownloadBatchUpscaler.kt"
            "$REPO_ROOT/upscale/src/main/kotlin/upscale/native/SimpleResampler.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/android/graphics/GraphicsStub.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/android/os/Build.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/logcat/LogPriority.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/tachiyomi/core/common/util/system/LogcatStub.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/tachiyomi/core/common/util/system/ImageUtilStub.kt"
        )
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/upscale/src/main/kotlin/upscale/core" \
                 "$REPO_ROOT/upscale/src/main/kotlin/upscale/identity" \
                 "$REPO_ROOT/upscale/src/main/kotlin/upscale/policy" \
                 "$REPO_ROOT/upscale/src/main/kotlin/upscale/status" \
                 "$REPO_ROOT/scripts/kotlinc-check/harness/upscaledownload" \
                 -name '*.kt' 2>/dev/null | sort -u
        )
        UPSCALE_CP=":$COROUTINES"
    fi
    # Issue #183: native inference is exclusive, a reader never waits behind queued download
    # pages, and download rewriting yields entirely while a reader is open. Both gates are pure
    # coroutine code, so their ordering is asserted here.
    case "$NAME" in
        InferencePriorityHarness)
            SOURCES=("$REPO_ROOT/upscale/src/main/kotlin/upscale/native/InferenceGate.kt")
            UPSCALE_CP=":$COROUTINES" ;;
        ReaderUpscaleGateHarness)
            SOURCES=("$REPO_ROOT/app/src/main/java/upscale/app/ReaderUpscaleGate.kt")
            UPSCALE_CP=":$COROUTINES" ;;
    esac

    # The WebGPU reader's pure policy. Each of these files carries no Android import precisely so it
    # can be compiled here directly rather than stubbed: a stub would be a *copy*, and a test that
    # asserts the copy proves nothing about the thing that runs. What stays in the viewer (the
    # ActivityManager reads, the page cache, the state machine) is covered by check.sh.
    WEBGPU_DIR="$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu"
    # The app-wide memory arithmetic. Same split as the reader's: the pure class fold and ceilings
    # live in core:common with no Android import, and DeviceMemory.kt (which reads ActivityManager)
    # is covered by check.sh. Compiled directly rather than stubbed - a stub would be a copy, and
    # asserting a copy proves nothing about the thing that runs.
    case "$NAME" in
        DecodePriorityHarness|RenderDemandHarness)
            # The queue itself, generic precisely so this file can link the real class.
            SOURCES+=("$WEBGPU_DIR/PriorityDecodeQueue.kt" "$WEBGPU_DIR/WebGpuDecodePriority.kt") ;;
        ResidencyHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuResidencyPolicy.kt") ;;
        PageSwapHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuPageSwapPolicy.kt") ;;
        StuckLadderHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuStuckLadder.kt") ;;
        StreamOwnershipHarness)
            # Who owns a page while it is decoded: the streaming decode keeps it while it makes
            # progress, and hands it to the whole-file decode when it stops. Pure, so the real
            # rule runs here rather than a copy of it.
            SOURCES+=("$WEBGPU_DIR/HyoukanWebGpuStreamOwnership.kt") ;;
        PageLivenessHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuStuckLadder.kt" "$WEBGPU_DIR/RecoveredPageAction.kt") ;;
        SpreadMathHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuSpreadMath.kt") ;;
        MemoryBudgetHarness)
            # The reader's own budget arithmetic, plus the shared vocabulary it now aliases
            # (DeviceTier / MemoryPressure and the fold). Both shared files are pure - no Android
            # import - which is exactly why the reader could adopt them without giving up the
            # offline harness that proves its ceilings.
            SOURCES+=("$WEBGPU_DIR/WebGpuMemoryMath.kt")
            SOURCES+=("$WEBGPU_DIR/WebGpuResourcePolicy.kt")
            SOURCES+=(
                "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/util/system/DeviceMemoryClass.kt"
                "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/util/system/DeviceMemoryMath.kt"
            ) ;;
        DeviceMemoryHarness)
            # The app-wide half: the tier fold and the ceilings that now govern Coil's image cache,
            # the JXL dimension cap, the RGB_565 decision, the fetch pool and the MTL RAM gate. Both
            # files are pure (no Android import), which is exactly why they can be compiled here.
            SOURCES+=(
                "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/util/system/DeviceMemoryClass.kt"
                "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/util/system/DeviceMemoryMath.kt"
            ) ;;
        ImageValidationHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuImageValidation.kt") ;;
        ColumnWidthHarness)
            SOURCES+=("$WEBGPU_DIR/WebGpuColumnWidth.kt") ;;
        SessionHealthHarness)
            # The session verdict that decides whether a closed reader session records a strike.
            # Pure (no Android import) - it needs the policy for the loss threshold.
            SOURCES+=("$WEBGPU_DIR/WebGpuSessionHealth.kt" "$WEBGPU_DIR/WebGpuHealthPolicy.kt") ;;
        WebGpuHealthHarness)
            # The strike record's transitions (build scope, consecutive clearing, the cap) plus
            # the reported scenario driven end to end through the real session verdict.
            SOURCES+=("$WEBGPU_DIR/WebGpuHealthPolicy.kt" "$WEBGPU_DIR/WebGpuSessionHealth.kt") ;;
        WebGpuOfferHarness)
            # The provider's gate order, including that the renderer is not probed after an
            # earlier gate has already declined.
            SOURCES+=("$WEBGPU_DIR/WebGpuOffer.kt" "$WEBGPU_DIR/WebGpuHealthPolicy.kt") ;;
        ArtCnnPolicyHarness)
            SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/ArtCnnPolicy.kt") ;;
        SwapchainRecoveryHarness)
            # The surface-recovery ladder's order and boundaries. Pure, so the real table is linked.
            SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/SwapchainRecoveryPolicy.kt") ;;
        DeviceLossSignalHarness)
            # What a native failure message means. The 2026-11-27 PowerVR session lost its device
            # with no callback, and the readback's "[Device] is lost." was the only proof - so the
            # discriminator between a dead device and an ordinary map/buffer failure decides
            # whether the reader recovers or keeps drawing black. Pure, linked from the library.
            SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/DeviceLossSignal.kt") ;;
        UploadPaceHarness)
            # The upload throttle: a floor between uploads and a longer floor after a device loss,
            # which is what stops a fast scroll re-killing the driver. Pure, linked from the app.
            SOURCES+=("$WEBGPU_DIR/WebGpuUploadPace.kt") ;;
        GenerationCacheHarness)
            # Every device-bound cache in the renderer follows the device generation. A cached
            # sampler/layout/pipeline from a retired device is rejected by Dawn and, on PowerVR,
            # loses the replacement device on the submit - the 2026-11-29 M8_4G loss loop. Pure,
            # linked from the library.
            SOURCES+=("$REPO_ROOT/external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/GenerationCache.kt") ;;
        UploadGenerationHarness)
            # The adoption gate that decides whether a finished page upload belongs to the live
            # device. Pure, so the real rule is linked - the 2026-11-28 PowerVR report was this
            # rule reading a page shell's default instead of the upload's device.
            SOURCES+=("$WEBGPU_DIR/WebGpuUploadGeneration.kt") ;;
        DiagnosticsHarness)
            # The recorder's own facades are stubbed, so the run writes nothing.
            SOURCES+=("$WEBGPU_DIR/WebGpuDiagnostics.kt")
            SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/RenderProbe.kt")
            SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/GpuTrace.kt")
            SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/logcat/LogPriority.kt")
            SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/tachiyomi/core/common/util/system/LogcatStub.kt")
            SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/exh/log/XLogStub.kt") ;;
        MangaChapterVisibilityHarness)
            # Issue #153: execute the real details-screen visibility helper and domain merge /
            # blacklist rules against the legacy and fixed initial-snapshot simulations. Manga and
            # Chapter are linked too, so this is not a reimplementation of their priority fields.
            SOURCES=(
                "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/manga/MangaChapterVisibility.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/service/ChapterBlacklist.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/service/ChapterVisibility.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/model/Chapter.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/model/BookmarkColor.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/manga/model/Manga.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/manga/model/CustomMangaInfo.kt"
                "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/manga/model/CustomMangaInfoLookup.kt"
                "$REPO_ROOT/core/common/src/main/kotlin/mihon/core/common/extensions/JsonObject.kt"
                "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/preference/TriState.kt"
                "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/UpdateStrategy.kt"
                "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/EntryType.kt"
                "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SManga.kt"
                "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SMangaImpl.kt"
                "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SChapter.kt"
                "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SChapterImpl.kt"
                "$REPO_ROOT/scripts/kotlinc-check/stubs/android/annotation/SuppressLint.kt"
                "$REPO_ROOT/scripts/kotlinc-check/stubs/androidx/compose/runtime/Immutable.kt"
            ) ;;
        BlacklistRoundTripHarness)
            # Issue #68: the blacklist column's encoding must round-trip keys that carry free
            # text (scanlator names, embedded urls). Links the real domain key/matcher/visibility
            # functions and the real column adapter; SQLDelight's ColumnAdapter interface is
            # stubbed (one line, harness-only) and the JSON primitives need the serialization
            # runtime jars on both the compile and runtime classpaths.
            SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/service/ChapterBlacklist.kt")
            SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/service/ChapterVisibility.kt")
            SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/model/Chapter.kt")
            SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/chapter/model/BookmarkColor.kt")
            SOURCES+=("$REPO_ROOT/core/common/src/main/kotlin/mihon/core/common/extensions/JsonObject.kt")
            SOURCES+=("$REPO_ROOT/data/src/main/java/tachiyomi/data/BlacklistColumnAdapter.kt")
            SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/app/cash/sqldelight/ColumnAdapter.kt") ;;
    esac

    # KMK --> Stable per-page bookmark identity, normalization, resume and backup key mapping.
    if [ "$NAME" = "PageBookmarkHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/domain/src/main/java/tachiyomi/domain/pagebookmark/model/PageBookmark.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/models/BackupPageBookmark.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/models/PageBookmarkBackupMapping.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/model/PageBookmarkSelection.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/model/ReaderPage.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/model/InsertPage.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/model/ReaderItem.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/model/DownloadStream.kt"
            "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/Page.kt"
            "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/text/TextPage.kt"
            "$REPO_ROOT/core/common/src/main/kotlin/eu/kanade/tachiyomi/network/ProgressListener.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/android/net/Uri.kt"
            "$REPO_ROOT/scripts/kotlinc-check/harness/pagebookmark/eu/kanade/tachiyomi/ui/reader/model/ReaderChapter.kt"
        )
    fi
    # KMK <--

    # KMK --> Real StorageOverview policy checks (no Android / download provider dependencies).
    if [ "$NAME" = "StorageOverviewHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/storage/StorageOverview.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/manga/model/Manga.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/manga/model/CustomMangaInfo.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/manga/model/CustomMangaInfoLookup.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/category/model/Category.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/category/model/CategoryType.kt")
        SOURCES+=("$REPO_ROOT/core/common/src/main/kotlin/mihon/core/common/extensions/JsonObject.kt")
        SOURCES+=("$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/preference/TriState.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/UpdateStrategy.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/EntryType.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SManga.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SMangaImpl.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SChapter.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model/SChapterImpl.kt")
        SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/com/hippo/unifile/UniFile.kt")
        SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/android/annotation/SuppressLint.kt")
        SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/android/net/Uri.kt")
        SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/androidx/compose/runtime/Immutable.kt")
    fi
    # KMK <--

    # Issue-specific pure-JVM checks link the same production files the app uses. Their small
    # dependency additions stay scoped to the harness that needs them instead of raising the cost
    # of every other one-second check.
    FEATURE_CP=""
    SERIALIZATION_CP=""
    if [ "$NAME" = "StorageOverviewHarness" ] || [ "$NAME" = "MangaChapterVisibilityHarness" ]; then
        FEATURE_CP=":$COROUTINES:$(find_jar org.jetbrains.kotlinx kotlinx-serialization-json-jvm):$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm)"
    fi
    if [ "$NAME" = "PageBookmarkHarness" ]; then
        FEATURE_CP=":$COROUTINES:$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm):$(find_jar org.jetbrains.kotlinx kotlinx-serialization-protobuf-jvm)"
    fi
    if [ "$NAME" = "LibraryUpdateHarness" ] || [ "$NAME" = "SyncWorkHarness" ] || [ "$NAME" = "ContinuousChapterProgressHarness" ]; then
        FEATURE_CP=":$COROUTINES"
    fi
    # The continuous-window regression drives the real callback-lifetime adapter with coroutines.
    if [ "$NAME" = "DocumentHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/novel/NovelWindowGrowth.kt")
        FEATURE_CP=":$COROUTINES"
    fi
    if [ "$NAME" = "NovelPluginHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/novel/NovelPluginCodec.kt")
        SOURCES+=("$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/text/TextPage.kt")
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/source-api/src/commonMain/kotlin/eu/kanade/tachiyomi/source/model" \
                -name 'SChapter.kt' -o -name 'SChapterImpl.kt' \
                -o -name 'SManga.kt' -o -name 'SMangaImpl.kt' -o -name 'UpdateStrategy.kt' \
            2>/dev/null | sort -u
        )
        SOURCES+=("$REPO_ROOT/core/common/src/main/kotlin/mihon/core/common/extensions/JsonObject.kt")
        FEATURE_CP=":$COROUTINES:$(find_jar org.jetbrains.kotlinx kotlinx-serialization-json-jvm):$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm)"
    fi
    if [ "$NAME" = "MangaBakaSearchHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/track/mangabaka/MangaBakaSearchRequest.kt")
        FEATURE_CP=":$(find_jar com.squareup.okhttp3 okhttp-jvm):$(find_jar com.squareup.okio okio-jvm)"
    fi
    # Issue #185: the Cloudflare challenge registry parses the challenged URL with OkHttp and
    # parks requests on a coroutine deferred, so it needs both on the compile classpath.
    if [ "$NAME" = "CloudflareChallengeHarness" ] || [ "$NAME" = "CloudflareClearanceHarness" ]; then
        FEATURE_CP=":$COROUTINES:$(find_jar com.squareup.okhttp3 okhttp-jvm):$(find_jar com.squareup.okio okio-jvm)"
    fi
    if [ "$NAME" = "LogFilePolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/crash/CrashLogFilePolicy.kt")
    fi
    if [ "$NAME" = "CrashDiagnosticsHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/crash/CrashDeviceDiagnostics.kt")
    fi
    # Issue #171: the model-set policy that decides which files the app installs. The manifest
    # contract and the policy are separate files with no Android import, so the real rule runs
    # here; @Serializable only needs the annotation on the compile classpath.
    if [ "$NAME" = "EngineModelSetHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/yakuyomi-engine/src/main/kotlin/exh/yakuyomi/RemoteModel.kt"
            "$REPO_ROOT/yakuyomi-engine/src/main/kotlin/exh/yakuyomi/EngineModelSet.kt"
        )
        FEATURE_CP=":$COROUTINES:$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm)"
    fi
    if [ "$NAME" = "SpreadLifecycleHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuSpreadLifecycle.kt")
    fi
    # Issue #167: the policy that decides which decoder measures a cover. The platform has no
    # JXL or JP2 decoder, and none for AVIF or HEIF below the API levels that added them, so a
    # cover in one of those formats used to render with no ratio and no colours. The policy is
    # pure - no Android import - and the format enum comes from the offline ImageUtil stub.
    if [ "$NAME" = "CoverDecodePolicyHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/coil/CoverDecodePolicy.kt"
            "$REPO_ROOT/scripts/kotlinc-check/stubs/tachiyomi/core/common/util/system/ImageUtilStub.kt"
        )
    fi
    if [ "$NAME" = "CustomCoverBackupHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/create/creators/CustomCoverBackup.kt")
    fi
    # Issue #129: the backup write that died asking the heap for one array the size of the whole
    # library. Links the real framing (BackupStreamWrite), the real bounded-ordered entry stream
    # (BackupEntryStream) and - crucially - the real reader (BackupReader), so the bytes the writer
    # frames are walked by the code that reads backups on the device. No serialization plugin is
    # needed: the harness supplies the encoded payloads itself and asserts the framing, which is
    # the part that had to change.
    if [ "$NAME" = "BackupStreamWriteHarness" ]; then
        SOURCES=(
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/create/BackupStreamWrite.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/create/BackupEntryStream.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/create/BackupOutputCleanup.kt"
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/backup/BackupReader.kt"
            # BackupReader's decode of an entry and of the metadata goes through the generated
            # serializers, which need the domain model tree and the serialization plugin. The stub
            # carries the field numbers the reader walks so its framing and ceilings run here; the
            # Gradle test against the real models is the seam for the encode/decode half. It lives
            # beside the harness rather than in ../stubs so `check.sh` - which compiles every stub
            # against whatever file it is pointed at - does not resolve the real backup models to
            # this one.
            "$HARNESS_DIR/BackupModelStub.kt"
        )
        # runBlocking/yield drive the bounded entry stream, so the coroutines jar rides along: it is
        # needed on the compile classpath for the suspend signatures and on the runtime one.
        SERIALIZATION_CP=":$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm):$(find_jar org.jetbrains.kotlinx kotlinx-serialization-protobuf-jvm):$(find_jar com.squareup.okio okio-jvm):$COROUTINES"
    fi
    if [ "$NAME" = "ImportCoverHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/mihon/feature/libraryimport/domain/ImportCoverEnrichment.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/data/track/core/TrackerId.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/importer/model/ImportSession.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/importer/model/ImportEntry.kt")
        FEATURE_CP=":$COROUTINES:$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm)"
    fi
    if [ "$NAME" = "NovelPreferenceHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/setting/NovelTypographyPreferences.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/setting/NovelTypographySettingKeys.kt")
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/novel/NovelHighlights.kt")
        SOURCES+=("$REPO_ROOT/scripts/kotlinc-check/stubs/android/webkit/JavascriptInterface.kt")
        while IFS= read -r f; do SOURCES+=("$f"); done < <(
            find "$REPO_ROOT/core/common/src/main/kotlin/tachiyomi/core/common/preference" \
                -name 'Preference.kt' -o -name 'PreferenceStore.kt' -o -name 'SettingKey.kt' -o -name 'InMemoryPreferenceStore.kt' \
            2>/dev/null | sort -u
        )
        FEATURE_CP=":$COROUTINES:$(find_jar dev.zacsweers.metro runtime-jvm)"
    fi

    # The blacklist harness drives the real JSON primitives, so the serialization runtime
    # rides both the compile and the runtime classpath for that one harness.
    BLACKLIST_CP=""
    RUN_CP=""
    if [ "$NAME" = "BlacklistRoundTripHarness" ]; then
        JSON_JAR=$(find_jar org.jetbrains.kotlinx kotlinx-serialization-json-jvm)
        CORE_JAR=$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm)
        BLACKLIST_CP=":$JSON_JAR:$CORE_JAR"
        RUN_CP=":$JSON_JAR:$CORE_JAR"
    fi

    # The upscale manifest harness reads the real app/src/main/assets/upscale_models.json through
    # the JSON tree API and compiles the real spec type (UpscaleModels.kt) to assert the padding /
    # border-crop contract. No generated serializers are involved, so only the runtime jars ride.
    UPSCALE_MODEL_CP=""
    if [ "$NAME" = "UpscaleManifestHarness" ]; then
        JSON_JAR=$(find_jar org.jetbrains.kotlinx kotlinx-serialization-json-jvm)
        CORE_JAR=$(find_jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm)
        SOURCES+=("$REPO_ROOT/upscale/src/main/kotlin/upscale/model/UpscaleModels.kt")
        UPSCALE_MODEL_CP=":$JSON_JAR:$CORE_JAR"
    fi

    # The serialization compiler plugin. Only this harness needs it: the backup reader decodes an
    # entry through the generated serializer, so the stub model classes it links against need the
    # plugin to produce one. Everything else here compiles against the runtime jars alone.
    # The plugin is version-locked to the compiler: the Gradle cache carries 2.3.21 and 2.4.10 for
    # it but 2.4.20 for the compiler, and a mismatched pair fails inside codegen with an opaque
    # "unable to transform declaration". So the pinned compiler comes out of the same collection.
    PLUGIN_ARGS=()
    if [ "$NAME" = "BackupStreamWriteHarness" ]; then
        PLUGIN_VERSION="2.4.10"
        PLUGIN=$(find "$CACHE/org.jetbrains.kotlin/kotlin-serialization-compiler-plugin-embeddable/$PLUGIN_VERSION" \
            -name '*.jar' 2>/dev/null | grep -vE -- '-(sources|javadoc)\.jar$' | sort -V | tail -1)
        [ -n "$PLUGIN" ] || die "serialization compiler plugin $PLUGIN_VERSION is not in the Gradle cache"
        PINNED_COMPILER=$(find "$CACHE/org.jetbrains.kotlin/kotlin-compiler-embeddable/$PLUGIN_VERSION" \
            -name '*.jar' 2>/dev/null | grep -vE -- '-(sources|javadoc)\.jar$' | sort -V | tail -1)
        [ -n "$PINNED_COMPILER" ] || die "kotlin-compiler-embeddable $PLUGIN_VERSION is not in the Gradle cache"
        PLUGIN_ARGS=(-Xplugin="$PLUGIN")
        COMPILER_CP="$PINNED_COMPILER:$STDLIB:$REFLECT:$COROUTINES:$ANNOTATIONS"
    fi

    # The in-app updater's version math: the real interactor plus the model and service interface
    # it is built from. Metro's @Inject marker is compile-only (annotations are erased), and
    # runBlocking drives the suspend entry point. This is the code that decides whether a stable
    # build compares semantic versions and a beta build compares `r<commitCount>` tags.
    RELEASE_CP=""
    if [ "$NAME" = "ReleaseVersionHarness" ]; then
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/release/interactor/GetApplicationRelease.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/release/model/Release.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/release/service/ReleaseService.kt")
        # @Inject lives in metro-runtime, not metro-common.
        RELEASE_CP=":$COROUTINES:$(find_jar dev.zacsweers.metro runtime-jvm)"
    fi

    if [ "$NAME" = "SeriesFolderPolicyHarness" ]; then
        SOURCES+=("$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/library/SeriesFolderPolicy.kt")
        # The policy speaks the domain's series models; the harness compiles the real ones.
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/series/model/SeriesGroup.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/series/model/SeriesGroupMember.kt")
        SOURCES+=("$REPO_ROOT/domain/src/main/java/tachiyomi/domain/series/model/SeriesGroupWithMembers.kt")
    fi

    OUT=$(mktemp -d)
    if [ "$NAME" = "WebGpuTapNavigationHarness" ]; then
        python3 "$REPO_ROOT/scripts/kotlinc-check/harness/issue144/prepare_webgpu_tap_path.py" \
            "$REPO_ROOT/app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt" \
            "$OUT/WebGpuTapPath.kt" || die "could not extract the real WebGPU tap path"
        SOURCES+=("$OUT/WebGpuTapPath.kt")
    fi
    echo "== $NAME =="
    # A hard compile error must fail the run, not fall through to "class not found".
    # Annotations on the compile classpath: kotlinc 2.4 codegen emits nullability annotations.
    # -jvm-target 17 is the project's target; the cached jars are built for JVM 11+ and the
    # compiler's default (1.8) refuses to inline them.
    if ! java -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
            -no-stdlib -nowarn -jvm-target 17 "${PLUGIN_ARGS[@]}" -cp "$STDLIB:$ANNOTATIONS$KXML_CP$MTL_CP$UPSCALE_CP$BLACKLIST_CP$RELEASE_CP$FEATURE_CP$SERIALIZATION_CP$UPSCALE_MODEL_CP" -d "$OUT/classes" "${SOURCES[@]}" "${OPF_SOURCES[@]}" "$MAIN" 2>&1 \
            | grep -E 'error:' | grep -vE 'unresolved reference'; then
        :
    else
        echo "  !! $NAME failed to compile"
        FAILED=$((FAILED + 1))
        rm -rf "$OUT"
        continue
    fi

    # Kotlin file-facade class for a top-level main() is the file name plus "Kt".
    if java -cp "$OUT/classes:$STDLIB:$ANNOTATIONS$KXML_CP$MTL_CP$UPSCALE_CP$RUN_CP$RELEASE_CP$FEATURE_CP$SERIALIZATION_CP$UPSCALE_MODEL_CP" "${NAME}Kt" 2> "$OUT/run.err"; then
        RAN=$((RAN + 1))
    else
        # A runtime crash must name the crash: everything above succeeds and passes silently
        # until some environment the desktop JVM does not give us surfaces here (a parser
        # feature, a missing class), so the hidden stderr said "exited non-zero" and nothing else.
        echo "  !! $NAME exited non-zero"
        sed -n '1,20p' "$OUT/run.err"
        FAILED=$((FAILED + 1))
    fi
    rm -rf "$OUT"
done

if [ "$MATCHED" -eq 0 ]; then
    die "no harness matched '${FILTER}' in $HARNESS_DIR"
elif [ "$RAN" -eq 0 ]; then
    die "$MATCHED harness(es) matched '${FILTER}' but all failed — see FAIL lines above"
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "OK — $RAN harness(es) passed"
else
    echo "FAIL — $FAILED of $RAN harness(es) failed"
    exit 1
fi
