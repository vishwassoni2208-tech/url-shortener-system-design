package dev.linksmith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class DestinationPolicyTest {
    private final DestinationPolicy policy = new DestinationPolicy("https://sho.rt", "");

    @ParameterizedTest
    @ValueSource(strings = {
        "", "//example.org", "mailto:tester@example.org", "javascript:alert(1)",
        "http://127.1", "http://0x7f000001", "http://[::1]", "http://localhost",
        "http://internal.lan", "https://user:pass@example.org/", "https://sho.rt/recursive",
        "https://foo.bar:8080", "https://example.org/path\r\nX-header: value",
        "https://example.org\\@evil.org", "https://example.org./", "https://a.123"
    })
    void rejectsInvalidOrAmbiguousAddresses(String url) {
        assertThrows(IllegalArgumentException.class, () -> policy.validate(url));
    }

    @Test
    void keepsPathQueryAndFragmentWithoutDoubleEncoding() {
        assertEquals("https://example.org/a%20b?q=%C3%A9#here",
                policy.validate(" HTTPS://example.org/a%20b?q=é#here "));
    }

    @Test
    void matchesExactDomainsOnly() {
        var strict = new DestinationPolicy("https://sho.rt", "example.org, www.example.org");
        assertEquals("http://example.org", strict.validate("http://example.org"));
        assertThrows(IllegalArgumentException.class, () -> strict.validate("https://fakeexample.org/"));
        assertThrows(IllegalArgumentException.class, () -> strict.validate("https://example.org.other.com/"));
    }
}
