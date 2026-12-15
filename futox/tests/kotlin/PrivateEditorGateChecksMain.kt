package org.futo.inputmethod.latin.uix

fun main() {
    listOf(PrivateEditorGateChecks::irreversibleRevocationAndSuccessorIsolation,
        PrivateEditorGateChecks::revocationSerializesWithInFlightOperation).forEach {
        it()
        println("PASS ${it.name}")
    }
}
