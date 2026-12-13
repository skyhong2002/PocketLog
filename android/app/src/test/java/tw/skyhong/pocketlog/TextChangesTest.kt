package tw.skyhong.pocketlog

import org.junit.Assert.assertEquals
import org.junit.Test

class TextChangesTest {
    @Test fun distantChangesSkipUnchangedPassage() {
        val middle = "段落".repeat(160)
        assertEquals(listOf(TextChange(0, 0, "頭", "開"), TextChange(321, 321, "尾", "末")),
            textChanges("頭${middle}尾", "開${middle}末"))
    }

    @Test fun offsetsCountCodePointsAndRespectPriorInsertions() {
        assertEquals(listOf(TextChange(1, 1, "", "🍎"), TextChange(2, 3, "🌙", "")),
            textChanges("甲乙🌙", "甲🍎乙"))
        assertEquals(emptyList<TextChange>(), textChanges("同", "同"))
        assertEquals(listOf(TextChange(0, 0, "", "字")), textChanges("", "字"))
        assertEquals(listOf(TextChange(0, 0, "字", "")), textChanges("字", ""))
    }
}
