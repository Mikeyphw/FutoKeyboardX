package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val checks = listOf(InstagramRouteChecks::editorReasons,
        InstagramRouteChecks::diagnosticMatchesActualGate,
        InstagramRouteChecks::liveSessionReview,
        InstagramRouteChecks::mediaReasonsAndBoundaries,
        InstagramRouteChecks::mediaMatchesActualGate,
        InstagramRouteChecks::independentStandardRoute)
    checks.forEach { it(InstagramRouteChecks()); println("PASS ${it.name}") }
    println("${checks.size} Instagram route behavior checks passed")
}
