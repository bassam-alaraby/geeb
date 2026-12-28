package dev.geeb.wallet

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import org.junit.Assert.assertFalse

internal fun ComposeContentTestRule.assertNoPaymentLeak(vararg forbiddenSubstrings: String) {
    val strings = onAllNodes(isRoot())
        .fetchSemanticsNodes()
        .flatMap(::collectSemanticsStrings)
    for (value in strings) {
        for (forbidden in forbiddenSubstrings) {
            assertFalse(
                "Sensitive value '$forbidden' leaked in semantics: '$value'",
                value.contains(forbidden),
            )
        }
    }
}

internal fun collectSemanticsStrings(root: SemanticsNode): List<String> {
    val results = mutableListOf<String>()
    root.config.getOrNull(SemanticsProperties.Text)?.forEach { results += it.text }
    root.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { results += it }
    root.config.getOrNull(SemanticsProperties.StateDescription)?.let { results += it }
    root.children.forEach { results += collectSemanticsStrings(it) }
    return results
}
