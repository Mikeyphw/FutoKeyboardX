package org.futo.inputmethod.latin.uix

fun main() {
    listOf(PrivateHardwareKeysChecks::pairedEventsStayWithOwner,
        PrivateHardwareKeysChecks::unmatchedAndOverlappingEvents).forEach {
        it()
        println("PASS ${it.name}")
    }
}
