import {
  openCommand,
  clickButton,
  submitModal,
  findV2Component,
  containers,
  headings,
  Ctx,
} from '../helpers/botRequest';
import { playerCtx, testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /chat is the landing block of the menu engine and nothing else. Send, Whisper and History
 * cover the player side, and a GM also gets Announce, Export and Clear. The panel carries no
 * "More actions…" select, because every chat action already has a button.
 */
liveDescribe('/chat hub', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId, gm: true };
  const player: Ctx = playerCtx();

  test('a GM sees the six controls and no group select', async () => {
    const res = await openCommand('chat', ctx);
    expect(containers(res)).toHaveLength(1);
    expect(headings(res)).toHaveLength(1);
    for (const id of ['chat:send', 'chat:whisper', 'chat:history', 'chat:announce', 'chat:export', 'chat:clear']) {
      expect(findV2Component(res, id)).toBeDefined();
    }
    expect(findV2Component(res, 'menu:close')).toBeDefined();
    expect(findV2Component(res, 'menu:grp')).toBeUndefined();
  });

  test('a player sees no GM control', async () => {
    const res = await openCommand('chat', player);
    expect(findV2Component(res, 'chat:send')).toBeDefined();
    expect(findV2Component(res, 'chat:whisper')).toBeDefined();
    expect(findV2Component(res, 'chat:history')).toBeDefined();
    expect(findV2Component(res, 'chat:announce')).toBeUndefined();
    expect(findV2Component(res, 'chat:export')).toBeUndefined();
    expect(findV2Component(res, 'chat:clear')).toBeUndefined();
  });

  test('Send opens a message modal, and submitting posts it', async () => {
    const opened = await clickButton('chat:send', ctx);
    expect(opened.modalId).toBe('chat:send');
    const res = await submitModal('chat:send', { message: 'hello table' }, ctx);
    expect(res.embeds.length + res.messages.length).toBeGreaterThanOrEqual(1);
  });

  test('History answers with recent chat', async () => {
    const res = await clickButton('chat:history', ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
  });

  test('an unknown whisper target names the users the world has', async () => {
    const res = await submitModal('chat:whisper', { to: 'nobody-at-all', message: 'psst' }, ctx);
    expect(res.embeds[0]?.title).toBe('No such player');
    expect(res.embeds[0]?.description ?? '').toContain('The users are:');
  });

  test('Whisper resolves a typed name to a Foundry user', async () => {
    const opened = await clickButton('chat:whisper', ctx);
    expect(opened.modalId).toBe('chat:whisper');
    // The world names its own users in the error above, so the suite needs no fixture.
    const listing = await submitModal('chat:whisper', { to: 'nobody-at-all', message: 'x' }, ctx);
    const first = (listing.embeds[0]?.description ?? '').split('The users are: ')[1]?.split(/[,.]/)[0];
    expect(first).toBeTruthy();
    const res = await submitModal('chat:whisper', { to: first!, message: 'psst' }, ctx);
    expect(res.embeds[0]?.title).toBe('Whisper sent');
  });

  test('a replayed GM control is refused for a player', async () => {
    for (const [id, label] of [['chat:announce', 'Announce'], ['chat:export', 'Export'], ['chat:clear', 'Clear']]) {
      const res = await clickButton(id, player);
      expect(res.modalId).toBeNull();
      expect(res.embeds[0]?.title).toBe('Not a GM');
      expect(res.embeds[0]?.description ?? '').toContain(`**${label}** needs a link to a Foundry user`);
    }
  });

  test('Clear asks a GM to confirm before it runs', async () => {
    const res = await clickButton('chat:clear', ctx);
    expect(findV2Component(res, 'menu:run')).toBeDefined();
    expect(findV2Component(res, 'menu:close')).toBeDefined();
  });
});
