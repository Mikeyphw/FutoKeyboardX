package org.futo.inputmethod.latin.uix.collections

fun main() {
    listOf(PrivateActivityAdmissionsChecks::oneShotComponentAndProcessIsolation,
        PrivateActivityAdmissionsChecks::expiresCancelsAndBoundsPendingLaunches).forEach { it(); println("PASS ${it.name}") }
}
