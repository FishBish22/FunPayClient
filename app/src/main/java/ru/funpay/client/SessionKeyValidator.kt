package ru.funpay.client

object SessionKeyValidator {
    fun isValid(value: String): Boolean {
        val key = value.trim()
        return key.isNotEmpty() &&
            key.length <= 4096 &&
            key.none { it.isWhitespace() || it == ';' || it == '\u0000' }
    }
}
