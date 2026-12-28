package com.agentik8.myradio;
import org.junit.Test;
import static org.junit.Assert.*;
public class UrlPolicyTest {
    private static final int LIMIT=2048;
    @Test public void acceptsHttpAndHttps() {
        assertTrue(UrlPolicy.isValidHttpUrl("http://radio.example:8000/live",LIMIT));
        assertTrue(UrlPolicy.isValidHttpUrl("https://radio.example/live?token=abc",LIMIT));
    }
    @Test public void rejectsUnsupportedOrMalformedUrls() {
        assertFalse(UrlPolicy.isValidHttpUrl("ftp://radio.example/live",LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl("file:///etc/passwd",LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl("https:///missing-host",LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl("https://bad host/live",LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl("https://radio.example:0/live",LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl("https://radio.example:65536/live",LIMIT));
    }
    @Test public void rejectsWhitespaceAndOversizedInput() {
        assertFalse(UrlPolicy.isValidHttpUrl(" https://radio.example/live",LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl("https://radio.example/live\n",LIMIT));
        char[] chars=new char[LIMIT+1]; java.util.Arrays.fill(chars,'x');
        assertFalse(UrlPolicy.isValidHttpUrl("https://radio.example/"+new String(chars),LIMIT));
        assertFalse(UrlPolicy.isValidHttpUrl(null,LIMIT));
    }
}
