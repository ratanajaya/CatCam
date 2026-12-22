package com.catcam.shared

/** Keep leading zeroes. Accept the grouped display form as well as plain digits. */
internal object PairCode {
    const val LENGTH = 8
    fun input(raw: String): String? = raw.filterNot { it.isWhitespace() || it == '-' }
        .takeIf { it.length <= LENGTH && it.all { c -> c in '0'..'9' } }

    fun display(code: String): String {
        require(code.length == LENGTH && input(code) == code)
        return code.chunked(4).joinToString(" ")
    }
}
