package io.github.threehats.portal.persistence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * Proves, with no database, that the delete of the links of a guild has the guild as its only
 * condition. A condition on the world would keep the rows of other worlds and the rows with no
 * world. {@code UserMappingRepositoryTest} runs the same delete on PostgreSQL.
 */
class UserMappingRepositoryDeleteTest {

    @Test
    void theDeleteOfAGuildHasOnlyTheGuildAsCondition() {
        UserMappingRepository repo = spy(new UserMappingRepository());
        doReturn(3L).when(repo).delete("guildId", "900");

        assertEquals(3L, repo.deleteGuild("900"));

        verify(repo).delete("guildId", "900");
    }
}
