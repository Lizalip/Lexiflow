package app.lexiflow.ui;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class R07AssignmentTest {
    @Test public void decodesNewAssignmentAndPreservesTheDifferenceBetweenNullAndZero() throws Exception {
        var row = new JSONObject("""
                {"id":"assignment","title":"Pilot","link_id":"student-link","package_sha256":"pin",
                 "target_lang":"de","items":[{"entry_id":"entry","sense_id":"sense"}],
                 "progress":{"mastered_count":null,"total":1,"revision":0,"updated_at":null}}
                """);
        assertNull(GuestApi.assignment(row).mastered());
        row.getJSONObject("progress").put("mastered_count",0).put("revision",1);
        assertEquals(Integer.valueOf(0),GuestApi.assignment(row).mastered());
        assertEquals("sense",GuestApi.assignment(row).words().get(0).sense());
    }
}
