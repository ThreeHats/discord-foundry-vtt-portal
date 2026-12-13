package io.github.threehats.portal.format;

import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that a message with Foundry text pings only the verified links that it names. */
class PingsTest {

    private static final String LINKED = "111111111111111111";
    private static final String UNLINKED = "999999999999999999";

    @Test
    void anUnlinkedIdInTheTextDoesNotPing() {
        MessageCreateData data = Pings.onlyLinked(new MessageCreateBuilder()
            .setContent("**<@" + UNLINKED + ">** is now **Prone** @everyone " + Pings.mention(LINKED)), LINKED)
            .build();

        assertTrue(data.getAllowedMentions().isEmpty());
        assertEquals(Set.of(LINKED), data.getMentionedUsers());
        assertTrue(data.getMentionedRoles().isEmpty());
    }

    @Test
    void aMessageWithNoLinkPingsNobody() {
        MessageCreateData data = Pings.onlyLinked(new MessageCreateBuilder()
            .setContent("Scene: **<@" + UNLINKED + ">**"), (String) null)
            .build();

        assertTrue(data.getAllowedMentions().isEmpty());
        assertTrue(data.getMentionedUsers().isEmpty());
    }

    @Test
    void anEditPingsOnlyTheLinkedUser() {
        MessageEditData data = Pings.onlyLinked(new MessageEditBuilder()
            .setContent(Pings.mention(LINKED) + " <@" + UNLINKED + ">"), LINKED)
            .build();

        assertTrue(data.getAllowedMentions().isEmpty());
        assertEquals(Set.of(LINKED), data.getMentionedUsers());
    }
}
