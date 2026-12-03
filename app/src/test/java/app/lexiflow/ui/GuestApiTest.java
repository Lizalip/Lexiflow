package app.lexiflow.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class GuestApiTest {
    @Test public void acceptsUnsyncedAssignmentsAndRejectsInvalidAggregates() {
        assertTrue(GuestApi.validProgress(null,3,3,0));
        assertTrue(GuestApi.validProgress(0,3,3,1));
        assertTrue(GuestApi.validProgress(3,3,3,2));
        assertFalse(GuestApi.validProgress(null,2,3,0));
        assertFalse(GuestApi.validProgress(4,3,3,1));
        assertFalse(GuestApi.validProgress(-1,3,3,1));
        assertFalse(GuestApi.validProgress(0,3,3,-1));
    }

    @Test public void onlyAcceptsHttpsOrigins() {
        assertNotNull(GuestApi.validOrigin("https://lexiflow.example:8443/"));
        assertNull(GuestApi.validOrigin("http://lexiflow.example"));
        assertNull(GuestApi.validOrigin("https://a@lexiflow.example"));
        assertNull(GuestApi.validOrigin("https://lexiflow.example/v1"));
        assertNull(GuestApi.validOrigin("https://lexiflow.example?x=1"));
        assertNull(GuestApi.validOrigin("https://lexiflow.example#fragment"));
    }

    @Test public void followsR07OneTimeCodeAndBearerShape() {
        assertTrue(GuestApi.validCode("aZ0_-".repeat(4)+"aZ"));
        assertFalse(GuestApi.validCode("a".repeat(21)));
        assertTrue(GuestApi.validToken("a".repeat(43)));
        assertFalse(GuestApi.validToken("a".repeat(42)+"\n"));
    }
}
