package voice.features.review

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import voice.core.strings.R as StringsR

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en")
class AskForReviewDialogSemanticsTest {
  // Keep the original rule scheduling for before/after semantics comparisons.
  @Suppress("DEPRECATION")
  @get:Rule
  val compose = createComposeRule()

  private val context: Context get() = ApplicationProvider.getApplicationContext()

  @Test
  fun SHUI03_eachRatingHasAnAccessibleNameRoleAndSelection() {
    showDialog()
    dumpTree("initial")
    for (rating in 1..5) {
      val option = compose.onNode(ratingName(rating), useUnmergedTree = true)
      option.assertExists("A screen reader must identify rating $rating without relying on the animation")
      option.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
      if (rating == 5) option.assertIsSelected() else option.assertIsNotSelected()
    }
    compose.onAllNodes(
      SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
      useUnmergedTree = true,
    ).assertCountEquals(1)
  }

  @Test
  fun SHUI03_accessibleSelectionUpdatesStateAndSubmitsThatRating() {
    var submitted: Int? = null
    showDialog(onReview = { submitted = it })
    dumpTree("before-accessible-choice")
    compose.onNode(ratingName(2), useUnmergedTree = true).performClick()
    dumpTree("after-accessible-choice")
    for (rating in 1..5) {
      val option = compose.onNode(ratingName(rating), useUnmergedTree = true)
      if (rating == 2) option.assertIsSelected() else option.assertIsNotSelected()
    }
    compose.onNode(hasText(context.getString(StringsR.string.review_request_action_rate))).performClick()
    compose.runOnIdle { assertEquals(2, submitted) }
  }

  @Test
  fun controlSHUI03_existingVisualInputsAlreadySubmitTheChosenRating() {
    var submitted: Int? = null
    showDialog(onReview = { submitted = it })
    val inputs = hasClickAction() and SemanticsMatcher("not a dialog action button") {
      it.config.getOrNull(SemanticsProperties.Role) != Role.Button
    }
    dumpTree("visual-control")
    compose.onAllNodes(inputs, useUnmergedTree = true).assertCountEquals(5)
    compose.onAllNodes(inputs, useUnmergedTree = true)[1].performClick()
    compose.onNode(hasText(context.getString(StringsR.string.review_request_action_rate))).performClick()
    compose.runOnIdle { assertEquals(2, submitted) }
  }

  @Test
  fun controlSHUI03_denyDoesNotSubmitDefaultRating() {
    var submitted: Int? = null
    var denied = 0
    showDialog(onReview = { submitted = it }, onDeny = { denied++ })
    compose.onNode(hasText(context.getString(StringsR.string.review_request_action_dismiss))).performClick()
    compose.runOnIdle {
      assertEquals(1, denied)
      assertNull(submitted)
    }
  }

  private fun ratingName(rating: Int): SemanticsMatcher {
    val label = if (rating == 1) "1 star" else "$rating stars"
    return hasContentDescription(label) or hasText(label)
  }

  private fun showDialog(
    onReview: (Int) -> Unit = {},
    onDeny: () -> Unit = {},
  ) {
    compose.setContent {
      MaterialTheme {
        AskForReviewDialog(onReview = onReview, onReviewDeny = onDeny, onDismiss = {})
      }
    }
    compose.waitForIdle()
  }

  private fun dumpTree(stage: String) {
    println(
      "SHUI03 real Play composable semantics [$stage]:\n${compose.onAllNodes(
        SemanticsMatcher("all") {
          true
        },
        useUnmergedTree = true,
      ).fetchSemanticsNodes().joinToString("\n") { it.config.toString() }}",
    )
  }
}
