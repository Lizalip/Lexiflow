package app.lexiflow.data;

import org.junit.Test;
import static org.junit.Assert.*;

public class AppEditionTest {
    @Test public void demoAndGuestShareCorpusPolicyButOnlyDemoCanSimulatePremium() {
        var demo = AppEdition.fromPackage("app.lexiflow.stage2demo",true);
        var guest = AppEdition.fromPackage("app.lexiflow.stage2guest",true);
        assertEquals(AppEdition.DEMO,demo);
        assertEquals(AppEdition.GUEST,guest);
        assertTrue(demo.researchDictionary());
        assertTrue(guest.researchDictionary());
        assertTrue(demo.mockEntitlements());
        assertFalse(guest.mockEntitlements());
    }

    @Test public void acceptedIdsAndReleaseCannotAccidentallyUseDemoMode() {
        assertEquals(AppEdition.STANDARD,AppEdition.fromPackage("app.lexiflow",true));
        assertFalse(AppEdition.fromPackage("app.lexiflow.stage2demo",false).mockEntitlements());
        assertEquals(AppEdition.RESEARCH,AppEdition.fromPackage("app.lexiflow.researchcheck",true));
    }
}
