package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

/** The clean screen finds Philips menu items by name, so another firmware's numbers are never written blindly. */
public class CleanJointMenuTest {

    // A cut-down menuitems/settings/structure, shaped like JointSpace 6.1 answers it.
    private static final String STRUCTURE = "{\"node\":{\"node_id\":1,\"context\":\"Setup_Menu\",\"data\":{\"nodes\":["
            + "{\"node_id\":100,\"context\":\"picture\",\"data\":{\"nodes\":["
            + "{\"node_id\":2130968747,\"context\":\"motion_style\",\"type\":\"LIST_NODE\",\"data\":{\"enums\":["
            + "{\"enum_id\":0},{\"enum_id\":3},{\"enum_id\":4}]}}]}},"
            + "{\"node_id\":200,\"context\":\"clock\",\"data\":{\"nodes\":["
            + "{\"node_id\":2130968712,\"context\":\"sleeptimer\",\"type\":\"SLIDER_NODE\","
            + "\"data\":{\"slider_data\":{\"min\":0,\"max\":180,\"step_size\":5}}}]}}]}}}";

    private Map<String, CleanJoint.Node> menu() throws Exception {
        return CleanJoint.findNodes(new JSONObject(STRUCTURE), CleanJoint.USED);
    }

    @Test
    public void findsNodesByContext() throws Exception {
        Map<String, CleanJoint.Node> m = menu();
        assertEquals(2130968747, m.get(CleanJoint.MOTION).id);
        assertEquals(2130968712, m.get(CleanJoint.SLEEP).id);
        assertNull("an item this firmware lacks stays unknown", m.get(CleanJoint.SAT));
    }

    @Test
    public void acceptsOnlyValuesTheFirmwareOffers() throws Exception {
        CleanJoint.Node motion = menu().get(CleanJoint.MOTION);
        assertTrue(motion.accepts("selected_item", 4));
        assertFalse(motion.accepts("selected_item", 5));
        assertFalse("a list takes no slider value", motion.accepts("value", 3));
        CleanJoint.Node sleep = menu().get(CleanJoint.SLEEP);
        assertTrue(sleep.accepts("value", 90));
        assertFalse("off the step", sleep.accepts("value", 92));
        assertFalse("past the end", sleep.accepts("value", 185));
    }

    @Test
    public void survivesTheCache() throws Exception {
        Map<String, CleanJoint.Node> back = CleanJoint.decode(CleanJoint.encode(menu()));
        assertEquals(2130968747, back.get(CleanJoint.MOTION).id);
        assertTrue(back.get(CleanJoint.MOTION).accepts("selected_item", 3));
        assertTrue(back.get(CleanJoint.SLEEP).accepts("value", 180));
    }
}
