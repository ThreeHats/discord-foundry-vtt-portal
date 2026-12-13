import { openCommand, Ctx } from '../helpers/botRequest';
import { testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

liveDescribe('/help', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId };

  test('names the app and lists the commands', async () => {
    const res = await openCommand('help', ctx);
    expect(res.embeds).toHaveLength(1);
    expect(res.embeds[0].title).toBe('Discord Foundry VTT Portal');
    const names = res.embeds[0].fields.map((f) => f.name);
    expect(names).toEqual(expect.arrayContaining(['/sheet', '/encounter', '/world']));
  });
});
