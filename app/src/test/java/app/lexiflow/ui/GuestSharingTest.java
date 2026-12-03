package app.lexiflow.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class GuestSharingTest {
    @Test public void aSharedDeviceProfileDoesNotResumeSharingAfterSwitchingBack() {
        String owner = GuestAccount.observeSharingAccount(null,"student-one");
        assertEquals("student-one",GuestAccount.observeSharingAccount(owner,"student-one"));
        String switched = GuestAccount.observeSharingAccount(owner,"student-two");
        assertNotEquals("student-two",switched);
        assertEquals(switched,GuestAccount.observeSharingAccount(switched,"student-one"));
    }
}
