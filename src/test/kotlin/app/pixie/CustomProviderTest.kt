package app.pixie

import app.pixie.data.CustomEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomProviderTest {
    @Test fun completesTheAddress() {
        assertEquals("https://api.x.de/v1/chat/completions", CustomEndpoint.normalize("api.x.de"))
        assertEquals("https://api.x.de/v1/chat/completions", CustomEndpoint.normalize(" https://api.x.de/v1/ "))
        assertEquals("https://api.x.de/v1/chat/completions", CustomEndpoint.normalize("https://api.x.de/v1/chat/completions"))
        assertEquals("https://api.x.de:8443/openai/chat/completions", CustomEndpoint.normalize("https://api.x.de:8443/openai"))
    }

    /** Der Schlüssel darf nie unverschlüsselt übers Netz gehen und nie in der Adresse stehen. */
    @Test fun refusesUnsafeAddresses() {
        for (bad in listOf("http://api.x.de/v1", "ftp://x.de", "https://user:pw@x.de/v1", "https://x.de/v1?key=abc", "", "https://", "javascript://x")) assertNull(bad, CustomEndpoint.normalize(bad))
    }
}
