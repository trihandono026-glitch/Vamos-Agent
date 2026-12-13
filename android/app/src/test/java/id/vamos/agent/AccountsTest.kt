package id.vamos.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountsTest {

    @Test
    fun profileNameIsStableAndPerAccount() {
        val a = MuseAccount.new("Akun A", "riset", 1L)
        val b = MuseAccount.new("Akun B", "builder", 2L)
        assertEquals(a.profileName, MuseAccount.profileNameFor(a.id))
        assertNotEquals(a.profileName, b.profileName)
        assertTrue(a.profileName.startsWith("vamos_"))
    }

    @Test
    fun badgeLetterFallsBackForBlankName() {
        val account = MuseAccount(
            id = "x",
            displayName = "  ",
            createdAtMillis = 0L,
        )
        assertEquals("V", account.badgeLetter)
    }

    @Test
    fun quotaIsHonestlyUnavailableWithoutSource() {
        assertEquals(QuotaState.Unavailable, currentQuotaState())
    }
}
