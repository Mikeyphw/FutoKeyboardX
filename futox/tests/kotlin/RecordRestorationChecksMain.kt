import org.futo.inputmethod.latin.uix.collections.ui.RecordRestorationChecks

fun main() {
    RecordRestorationChecks.reorderedAndHeaderOffset()
    RecordRestorationChecks.missingAmbiguousOrUnauthorized()
    RecordRestorationChecks.successorIsolationAndSingleConsumption()
    println("3 record restoration groups passed")
}
