package io.github.threehats.portal.capability;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CallerLinkTest {

    @Test
    void roleNameGivesTheFoundryNameOfEachRole() {
        assertEquals("Player", CallerLink.roleName(1));
        assertEquals("Trusted Player", CallerLink.roleName(2));
        assertEquals("Assistant GM", CallerLink.roleName(CallerLink.ASSISTANT_GM));
        assertEquals("Game Master", CallerLink.roleName(4));
    }

    @Test
    void aCodeLinkWithAnUnknownRoleIsValidAtThePlayerLevel() {
        CallerLink link = CallerLink.roleUnknown("FoundryUser00001", true);

        assertTrue(link.valid());
        assertFalse(link.roleKnown());
        assertEquals(AccessLevel.PLAYER, link.access());
    }

    @Test
    void aGmLinkWithAnUnknownRoleIsNotValid() {
        assertFalse(CallerLink.roleUnknown("FoundryUser00001", false).valid());
        assertFalse(CallerLink.byGm("FoundryUser00001", 3).valid());
        assertTrue(CallerLink.byGm("FoundryUser00001", 2).valid());
    }

    @Test
    void roleNameGivesNullForAnUnknownRole() {
        assertNull(CallerLink.roleName(0));
        assertNull(CallerLink.roleName(5));
    }
}
