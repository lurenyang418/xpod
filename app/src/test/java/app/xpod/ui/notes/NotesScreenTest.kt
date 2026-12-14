package app.xpod.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class NotesScreenTest {
  @Test
  fun insertMarkdownWrapsSelectionAndPlacesCursorBeforeSuffix() {
    val value = TextFieldValue("before after", selection = TextRange(7, 12))

    val result = insertMarkdownAtSelection(value, "**", "**", "text")

    assertEquals("before **after**", result.text)
    assertEquals(TextRange(14), result.selection)
  }

  @Test
  fun insertMarkdownWrapsReversedSelection() {
    val value = TextFieldValue("before after", selection = TextRange(12, 7))

    val result = insertMarkdownAtSelection(value, "**", "**", "text")

    assertEquals("before **after**", result.text)
    assertEquals(TextRange(14), result.selection)
  }

  @Test
  fun insertMarkdownKeepsCursorAfterInsertedPlaceholderAtEnd() {
    val value = TextFieldValue("before", selection = TextRange(6))

    val result = insertMarkdownAtSelection(value, "# ", "", "text")

    assertEquals("before# text", result.text)
    assertEquals(TextRange(12), result.selection)
  }

  @Test
  fun clampContentFieldValueEnforcesMaxLengthAndBoundsSelection() {
    val value =
        TextFieldValue(
            text = "abcdef",
            selection = TextRange(2, 6),
            composition = TextRange(3, 6),
        )

    val clamped = clampContentFieldValue(value, maxLength = 4)

    assertEquals("abcd", clamped.text)
    assertEquals(TextRange(2, 4), clamped.selection)
    assertEquals(TextRange(3, 4), clamped.composition)
  }
}
