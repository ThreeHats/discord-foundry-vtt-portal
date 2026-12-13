import { openCommand, selectMenu, findV2Component, submitModal, expectOneLandingPanel, Ctx } from '../helpers/botRequest';
import { testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /roll is both a one-shot command and a hub. A formula rolls at once, which keeps the
 * fastest path one message long. A bare /roll opens the menu engine at the roll hub, which
 * is where the table draws and the other roll actions of the registry live.
 */
liveDescribe('/roll', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId };

  test('a formula rolls at once and returns a result embed', async () => {
    const res = await openCommand('roll', ctx, { options: { formula: '2d6+3' } });
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
  });

  test('a bare /roll opens the roll hub as one panel', async () => {
    const res = await openCommand('roll', ctx);
    expectOneLandingPanel(res);
    const groups = findV2Component(res, 'menu:grp');
    expect(groups).toBeDefined();
    expect((groups?.options ?? []).map((o) => o.value)).toContain('Dice');
  });

  test('the Dice group holds the roll action, and it runs', async () => {
    const panel = await openCommand('roll', ctx);
    const groups = findV2Component(panel, 'menu:grp');
    expect(groups).toBeDefined();
    const list = await selectMenu(groups!.customId!, ['Dice'], ctx);
    const caps = findV2Component(list, 'menu:cap');
    expect((caps?.options ?? []).map((o) => o.value)).toContain('post_roll');

    // One modal completes the call, thus the row opens that modal with no form screen.
    const modal = await selectMenu(caps!.customId!, ['post_roll'], ctx);
    expect(modal.modalId).toMatch(/^menu:form:/);

    // The last answer completes the call, so the submit itself runs it.
    const rolled = await submitModal(modal.modalId!, { formula: '1d4' }, ctx);
    expect(rolled.embeds.length).toBeGreaterThanOrEqual(1);
  });
});
