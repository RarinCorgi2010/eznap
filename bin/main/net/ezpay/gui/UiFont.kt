package net.ezpay.gui

/** Kiểu chữ small-caps dùng thống nhất cho tiêu đề, nút và nhãn của toàn bộ UI EzPay. */
object UiFont {
    private val smallCaps = mapOf(
        'a' to 'ᴀ', 'b' to 'ʙ', 'c' to 'ᴄ', 'd' to 'ᴅ', 'e' to 'ᴇ', 'f' to 'ꜰ',
        'g' to 'ɢ', 'h' to 'ʜ', 'i' to 'ɪ', 'j' to 'ᴊ', 'k' to 'ᴋ', 'l' to 'ʟ',
        'm' to 'ᴍ', 'n' to 'ɴ', 'o' to 'ᴏ', 'p' to 'ᴘ', 'q' to 'ǫ', 'r' to 'ʀ',
        's' to 'ꜱ', 't' to 'ᴛ', 'u' to 'ᴜ', 'v' to 'ᴠ', 'w' to 'ᴡ', 'x' to 'x',
        'y' to 'ʏ', 'z' to 'ᴢ'
    )

    fun apply(text: String): String {
        val out = StringBuilder(text.length)
        var skipColorCode = false
        text.forEach { char ->
            if (skipColorCode) {
                out.append(char)
                skipColorCode = false
            } else if (char == '§' || char == '&') {
                out.append(char)
                skipColorCode = true
            } else {
                val lower = char.lowercaseChar()
                out.append(smallCaps[lower] ?: lower)
            }
        }
        return out.toString()
    }
}
