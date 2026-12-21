package ru.funpay.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionKeyValidatorTest {
    @Test fun acceptsNormalKey() {
        assertTrue(SessionKeyValidator.isValid("example-key_123"))
    }

    @Test fun rejectsEmptyKey() {
        assertFalse(SessionKeyValidator.isValid("  "))
    }

    @Test fun rejectsCookieDelimiter() {
        assertFalse(SessionKeyValidator.isValid("abc; other=value"))
    }

    @Test fun rejectsWhitespace() {
        assertFalse(SessionKeyValidator.isValid("abc def"))
    }

    @Test fun rejectsOversizedKey() {
        assertFalse(SessionKeyValidator.isValid("a".repeat(4097)))
    }
}
