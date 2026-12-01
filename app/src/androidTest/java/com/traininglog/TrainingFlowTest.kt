package com.traininglog

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class TrainingFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val context: Context get() = rule.activity

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun click(label: String) {
        val matcher = hasText(label) and hasClickAction()
        rule.waitUntilAtLeastOneExists(matcher, timeoutMillis = 15_000)
        val node = rule.onNode(matcher)
        runCatching { node.performScrollTo() }
        node.performClick()
    }
    private fun see(label: String) {
        rule.waitUntilAtLeastOneExists(hasText(label), timeoutMillis = 10_000)
        rule.onAllNodesWithText(label).onFirst().assertExists()
    }

    @Test fun firstLaunchRegisterRecordReuseAndReviewT01T09T10T11T25() {
        val today = LocalDate.now()
        see(text(R.string.register_first))
        see(text(R.string.totals, 0L, 0L))
        rule.onAllNodesWithContentDescription(text(R.string.heat_cell, today.display(), 0L, 0L, 0L))
            .onFirst().assertHasClickAction()

        click(text(R.string.register_first))
        rule.onNode(hasText(text(R.string.exercise_name)) and hasSetTextAction()).performTextInput("Squat")
        click(text(R.string.save))
        see("Squat")
        click(text(R.string.complete_set))
        see(text(R.string.set_done, 1, 10))
        rule.onNodeWithText("達成実績を獲得", substring = true).assertDoesNotExist()
        click(text(R.string.bulk_record))
        see(text(R.string.plan_review, 2, "10 / 10"))
        click(text(R.string.cancel))
        see(text(R.string.card_progress, 1, 3, 10L))
        click(text(R.string.bulk_record))
        click(text(R.string.confirm))
        see(text(R.string.card_progress, 3, 3, 30L))
        see(text(R.string.plan_achieved))
        rule.onNodeWithText("予定のセットがすべて完了しました！").assertDoesNotExist()

        click(text(R.string.back))
        click(text(R.string.back))
        see(text(R.string.totals, 3L, 30L))
        click(text(R.string.history))
        val openDay = hasText(text(R.string.open_selected, today.display())) and hasClickAction()
        rule.waitUntilAtLeastOneExists(openDay, timeoutMillis = 15_000)
        rule.onNode(openDay).performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        see(text(R.string.daily_record))
        see(text(R.string.actual_reps, "10 / 10 / 10"))
        click(text(R.string.reuse_day))
        rule.onNode(hasText(text(R.string.copy_date)) and hasSetTextAction())
            .performTextReplacement(today.minusDays(1).toString())
        click(text(R.string.copy))
        see(text(R.string.copy_result, 1, 0, 0, 0))
        click(text(R.string.back))
        click(text(R.string.stats))
        see(text(R.string.activity_count, 1))
        rule.onNodeWithText("継続の記録").assertDoesNotExist()
        see(text(R.string.badge_complete, text(R.string.badge_first_day)))
    }
}
