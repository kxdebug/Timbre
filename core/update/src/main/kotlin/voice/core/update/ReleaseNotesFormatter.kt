package voice.core.update

/**
 * One rendered line of a markdown release notes body. The dialog applies a
 * light style: headings are emphasized, bullets get a uniform marker, inline
 * markdown (links, images, bold) is reduced to its text, and blank lines turn
 * into [isSpacer] rows so the dialog can keep paragraphs apart instead of
 * printing everything as one dense block.
 */
data class ReleaseNotesLine(
  val text: String,
  val isHeading: Boolean = false,
  /** A blank line from the source, rendered as vertical breathing room. */
  val isSpacer: Boolean = false,
)

/**
 * Reduces a markdown release notes body to displayable lines: heading and
 * bullet markers become styles, links keep only their text, and blank lines
 * collapse into a single spacer between paragraphs (leading and trailing ones
 * are dropped). Unknown markdown is kept as plain text.
 */
fun formatReleaseNotes(markdown: String): List<ReleaseNotesLine> {
  val lines = mutableListOf<ReleaseNotesLine>()
  markdown.lines().forEach { rawLine ->
    val line = rawLine.trim()
    if (line.isEmpty()) {
      // one spacer per blank run, and never at the start: a spacer only buys
      // breathing room when there is already a block above it
      if (lines.isNotEmpty() && !lines.last().isSpacer) {
        lines += ReleaseNotesLine("", isSpacer = true)
      }
      return@forEach
    }
    val heading = line.startsWith("#")
    val bullet = !heading && (
      line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ") ||
        line == "-" || line == "*" || line == "+"
      )
    val raw = when {
      heading -> line.trimStart('#')
      bullet -> if (line.length > 2) line.substring(2) else ""
      else -> line
    }
    val text = cleanInlineMarkdown(raw)
    if (text.isEmpty()) {
      return@forEach
    }
    lines += if (bullet) {
      ReleaseNotesLine("•  $text")
    } else {
      ReleaseNotesLine(text, isHeading = heading)
    }
  }
  while (lines.lastOrNull()?.isSpacer == true) {
    lines.removeAt(lines.lastIndex)
  }
  return lines
}

private fun cleanInlineMarkdown(text: String): String {
  var result = text
  // images ![alt](url) and links [text](url) collapse to their text
  result = result.replace(Regex("!\\[([^\\]]*)]\\([^)]*\\)"), "$1")
  result = result.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
  // bold and italic markers
  result = result.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
  result = result.replace(Regex("\\*([^*]+)\\*"), "$1")
  return result.trim()
}
