import {
  openCommand,
  clickButton,
  selectMenu,
  findV2Component,
  flattenV2,
  expectOneLandingPanel,
  Ctx,
} from '../helpers/botRequest';
import { testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /party is one roster. The panel shows the character of every Foundry user with its hit
 * point meter and its conditions.
 */
liveDescribe('/party hub', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId };

  const text = (res: Awaited<ReturnType<typeof openCommand>>) =>
    flattenV2(res.v2Components).map((n) => n.content ?? '').join('\n');

  test('opens as one panel that holds the roster and the other actions', async () => {
    const res = await openCommand('party', ctx);
    expectOneLandingPanel(res);
    expect(findV2Component(res, 'party:refresh')).toBeDefined();
    expect(findV2Component(res, 'menu:close')).toBeDefined();
  });

  test('the roster names a character and draws a hit point meter for it', async () => {
    const res = await openCommand('party', ctx);
    const body = text(res);
    // One line per member: "**Name** *(User)*" and then the meter.
    expect(body).toMatch(/\*\*[^*]+\*\* \*\([^)]+\)\*/);
    expect(body).toMatch(/[█░]{10} \d+\/\d+/);
  });

  test('Refresh redraws the same panel with a fresh reading', async () => {
    const res = await clickButton('party:refresh', ctx);
    expect(findV2Component(res, 'party:refresh')).toBeDefined();
    expect(text(res)).toContain('### Party');
  });

  test('a group opens the registry actions of the party hub', async () => {
    const panel = await openCommand('party', ctx);
    const groups = findV2Component(panel, 'menu:grp');
    expect(groups).toBeDefined();
    const group = (groups!.options ?? [])[0]?.value;
    expect(group).toBeDefined();
    const res = await selectMenu(groups!.customId!, [group!], ctx);
    expect(findV2Component(res, 'menu:cap')).toBeDefined();
    expect(findV2Component(res, 'menu:back')).toBeDefined();
  });
});
