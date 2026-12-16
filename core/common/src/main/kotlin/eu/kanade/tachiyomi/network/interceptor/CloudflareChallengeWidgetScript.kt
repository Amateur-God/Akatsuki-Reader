package eu.kanade.tachiyomi.network.interceptor

// KMK -->
/**
 * Find the Cloudflare verification widget, hide unrelated page content and report its bounds.
 *
 * The rest of the page is hidden with `display: none`, never removed, so challenge scripts keep
 * working. If no widget can be found, nothing is hidden or reported by this script; the popup keeps
 * the unresolved page invisible unless the user explicitly expands it. A page that is itself a
 * Cloudflare challenge is reported separately, so it can be shown even when its widget could not be
 * located: a Turnstile in a frame this script cannot reach still has to be visible to the user.
 *
 * Ported from xkana-shii/komikku `ChallengeWidgetScript`, original author kana-shii
 * (deiimos.mars@gmail.com), Apache-2.0. Future commit trailer:
 * `Co-authored-by: kana-shii <deiimos.mars@gmail.com>`.
 */
object CloudflareChallengeWidgetScript {
    val SOURCE = """
        ;(() => {
            const widgetSelectors = [
                'iframe[src*="challenges.cloudflare.com"]',
                '.cf-turnstile', '#cf-turnstile', '[id^="cf-chl-widget"]', '#turnstile-wrapper',
            ]
            const containerSignals = ['input[name="cf-turnstile-response"]', '[data-sitekey]']
            const challengeSignals = [
                'script[src*="/cdn-cgi/challenge-platform/"]',
                '#challenge-form',
                '#challenge-running',
                '#cf-challenge-running',
            ]
            const challengeTitles = ['just a moment', 'attention required', 'checking your browser']
            const MIN = 20

            const deepQuery = (root, selector) => {
                const found = root.querySelector(selector)
                if (found) return found
                for (const el of root.querySelectorAll('*')) {
                    if (el.shadowRoot) {
                        const inner = deepQuery(el.shadowRoot, selector)
                        if (inner) return inner
                    }
                }
                return null
            }

            const big = (el) => {
                const r = el.getBoundingClientRect()
                return r.width >= MIN && r.height >= MIN
            }

            const findWidget = () => {
                for (const selector of widgetSelectors) {
                    const el = deepQuery(document, selector)
                    if (el && big(el)) return el
                }
                for (const selector of containerSignals) {
                    const el = deepQuery(document, selector)
                    if (!el) continue
                    // A hidden input is itself invisible, its container is the widget
                    const target = el.tagName === 'INPUT' ? el.parentElement : el
                    if (target && big(target)) return target
                }
                return null
            }

            const parentOf = (n) => n.parentElement || (n.getRootNode && n.getRootNode().host) || null
            const hide = (el) => el.style.setProperty('display', 'none', 'important')

            // A challenge page that cannot be sized still has to reach the user: the widget can sit
            // in a frame this script cannot reach, and hiding the page would leave nobody able to
            // verify (issue #185). An image or an ordinary page is not a challenge.
            const isChallengePage = () => {
                const title = (document.title || '').toLowerCase()
                for (const signal of challengeTitles) {
                    if (title.includes(signal)) return true
                }
                for (const selector of challengeSignals) {
                    if (deepQuery(document, selector)) return true
                }
                return false
            }
            const flatten = (el) => {
                for (const p of ['margin', 'padding', 'border']) el.style.setProperty(p, '0', 'important')
                for (const p of ['min-height', 'height', 'max-width']) {
                    el.style.setProperty(p, p === 'max-width' ? 'none' : 'auto', 'important')
                }
                el.style.setProperty('text-align', 'center', 'important')
            }

            const isolate = (widget) => {
                const keep = new Set()
                for (let n = widget; n; n = parentOf(n)) keep.add(n)
                for (const n of keep) {
                    const parent = n.parentNode
                    if (parent && parent.children) {
                        for (const sibling of parent.children) {
                            if (!keep.has(sibling) && !/^(SCRIPT|STYLE|LINK|META|TITLE)${'$'}/.test(sibling.tagName)) {
                                hide(sibling)
                            }
                        }
                    }
                    if (n !== widget && n !== document.documentElement) flatten(n)
                }
                document.documentElement.style.setProperty('overflow-x', 'hidden', 'important')
                if (document.body) {
                    document.body.style.setProperty('display', 'flex', 'important')
                    document.body.style.setProperty('flex-direction', 'column', 'important')
                    document.body.style.setProperty('align-items', 'center', 'important')
                }
            }

            let last = ''
            let lastChallenge = false
            let timer = 0
            const run = () => {
                timer = 0
                observer.disconnect()
                try {
                    const widget = findWidget()
                    if (widget) {
                        isolate(widget)
                        const r = widget.getBoundingClientRect()
                        const text = 'widget:' + [r.left + scrollX, r.top + scrollY, r.width, r.height]
                            .map((v) => Math.round(v)).join(',')
                        if (text !== last) {
                            last = text
                            mihon?.postMessage(text)
                        }
                    }
                    const challenge = isChallengePage()
                    if (challenge !== lastChallenge) {
                        lastChallenge = challenge
                        if (challenge) mihon?.postMessage('challenge:1')
                    }
                } finally {
                    observer.observe(document, { subtree: true, childList: true, attributes: true })
                }
            }
            const schedule = () => {
                if (!timer) timer = setTimeout(run, 50)
            }
            const observer = new MutationObserver(schedule)
            observer.observe(document, { subtree: true, childList: true, attributes: true })
            addEventListener('resize', schedule)
            addEventListener('load', schedule)
        })()
    """.trimIndent()
}
// KMK <--
