package com.kododake.aabrowser.web

/**
 * Injects `window.WebCar2` into every page loaded by WebCar2.
 *
 * The injected object exposes:
 *   window.WebCar2.mode          — "android_auto" | "phone"
 *   window.WebCar2.isAndroidAuto — boolean shorthand
 *   window.WebCar2.appVersion    — e.g. "1.6.35"
 *
 * It also fires a `webcar2ready` CustomEvent on window so pages can react
 * immediately if they load after the injection, or listen before load:
 *
 *   window.addEventListener('webcar2ready', e => {
 *       if (e.detail.isAndroidAuto) { /* car UI */ } else { /* phone UI */ }
 *   });
 */
object WebCar2Bridge {

    /** Returns the JS to inject in **Android Auto** mode. */
    fun aaJs(version: String): String = buildJs(isAA = true, version = version)

    /** Returns the JS to inject in **phone** mode. */
    fun phoneJs(version: String): String = buildJs(isAA = false, version = version)

    private fun buildJs(isAA: Boolean, version: String): String {
        val mode    = if (isAA) "android_auto" else "phone"
        val isAaStr = if (isAA) "true" else "false"
        return """
(function(){
    var info = {
        mode: '$mode',
        isAndroidAuto: $isAaStr,
        appVersion: '$version'
    };
    Object.defineProperty(window, 'WebCar2', {
        value: Object.freeze(info),
        writable: false,
        configurable: false
    });
    try {
        window.dispatchEvent(new CustomEvent('webcar2ready', { detail: info }));
    } catch(e) {}
})();
        """.trimIndent()
    }
}
