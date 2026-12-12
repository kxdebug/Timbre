package voice.core.update

import kotlin.test.Test
import kotlin.test.assertEquals

class ReleaseNotesFormatterTest {

  @Test
  fun `headings bullets links images and bold are reduced to display lines`() {
    val markdown = """
      ## What's Changed
      * fix: 在线书源设置不生效 @kxdebug
      - **新增** [下载页](https://example.com/download)
      ![logo](https://example.com/logo.png)
      Full Changelog: https://example.com/compare/v1..v2
    """.trimIndent()

    val lines = formatReleaseNotes(markdown)

    assertEquals(
      listOf(
        ReleaseNotesLine("What's Changed", isHeading = true),
        ReleaseNotesLine("•  fix: 在线书源设置不生效 @kxdebug"),
        ReleaseNotesLine("•  新增 下载页"),
        ReleaseNotesLine("logo"),
        ReleaseNotesLine("Full Changelog: https://example.com/compare/v1..v2"),
      ),
      lines,
    )
  }

  @Test
  fun `blank lines and marker only lines are dropped`() {
    val lines = formatReleaseNotes("## \n\n- \n正文")

    assertEquals(listOf(ReleaseNotesLine("正文")), lines)
  }

  @Test
  fun `heading level does not leak into the text`() {
    val lines = formatReleaseNotes("### 小标题")

    assertEquals(listOf(ReleaseNotesLine("小标题", isHeading = true)), lines)
  }

  @Test
  fun `blank lines collapse into a single spacer between paragraphs`() {
    val lines = formatReleaseNotes("## 新增\n\n- 甲\n\n\n- 乙")

    assertEquals(
      listOf(
        ReleaseNotesLine("新增", isHeading = true),
        ReleaseNotesLine("", isSpacer = true),
        ReleaseNotesLine("•  甲"),
        ReleaseNotesLine("", isSpacer = true),
        ReleaseNotesLine("•  乙"),
      ),
      lines,
    )
  }

  @Test
  fun `leading and trailing blank lines do not produce spacers`() {
    val lines = formatReleaseNotes("\n\n## 新增\n\n")

    assertEquals(listOf(ReleaseNotesLine("新增", isHeading = true)), lines)
  }
}
