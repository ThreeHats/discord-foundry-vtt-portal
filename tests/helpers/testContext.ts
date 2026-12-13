import type { Ctx } from './botRequest';

export interface TestContext {
  guildId: string;
  userId: string;
  foundryUserId: string;
}

export function testCtx(): TestContext {
  return {
    guildId: process.env.BOT_TEST_DISCORD_GUILD_ID || 'test-guild-001',
    userId: process.env.BOT_TEST_DISCORD_USER_ID || 'test-user-001',
    foundryUserId: process.env.BOT_TEST_FOUNDRY_USER_ID || 'tester',
  };
}

/**
 * The Discord user id of the player. It is short, because the mapping table holds a Discord
 * user id in 20 characters. It is not the id of a real Discord account.
 */
export const PLAYER_DISCORD_USER_ID = 'live-player';

/**
 * A member who is a player in Foundry and has no Manage Server permission.
 *
 * GM access comes from the Foundry role of the linked user. The `gm` flag of a request gives
 * only the Manage Server permission. Thus a player needs a link to a Foundry user with role 1
 * or 2. The player has a Discord user id of its own, because the endpoint writes the link on
 * each request, and one Discord user holds one link in a world.
 */
export function playerCtx(): Ctx {
  const foundryUserId = process.env.BOT_TEST_FOUNDRY_PLAYER_USER_ID;
  // A skipped suite still runs its describe block, thus only a live run needs the value.
  if (!foundryUserId && process.env.RUN_LIVE_TESTS) {
    throw new Error(
      'Set BOT_TEST_FOUNDRY_PLAYER_USER_ID in tests/.env.test to the id of a Foundry user ' +
        'with the Player or Trusted Player role.'
    );
  }
  return {
    guildId: testCtx().guildId,
    userId: PLAYER_DISCORD_USER_ID,
    foundryUserId,
    gm: false,
  };
}