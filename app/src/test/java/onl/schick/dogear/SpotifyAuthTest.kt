package onl.schick.dogear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyAuthTest {
    private val id = "0123456789abcdef0123456789abcdef"

    @Test
    fun `Client ID is accepted with surrounding spaces`() = assertEquals(id, parseClientId(" $id\n"))

    @Test
    fun `Anything else is not a client ID`() {
        listOf("", id.dropLast(1), id + "0", id.replace('a', 'g')).forEach { assertNull(parseClientId(it)) }
    }
}
