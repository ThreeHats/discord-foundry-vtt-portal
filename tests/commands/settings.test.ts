import {
  openCommand,
  clickButton,
  selectMenu,
  runAction,
  runDo,
  findComponent,
  findV2Component,
  flattenV2,
  Ctx,
  TestInteractionResponse,
} from '../helpers/botRequest';
import { playerCtx, testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /settings keeps its own controls and does not run on the menu engine.
 *
 * It is the only way to pair a relay, so it must open on a server that has no relay row yet,
 * which the engine needs before it can read the capability list. The panel is the status: one
 * card shows the relay, the world, the channels and the switches, and its buttons change them.
 *
 * The controls are declared as local actions, so the panel buttons, `/do` and
 * `/settings action:` all read one list. Their ids carry the hub name, as in
 * `settings:channels`, which no operationId can match.
 */
liveDescribe('/settings hub (GM)', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId, gm: true };

  const text = (res: TestInteractionResponse) =>
    flattenV2(res.v2Components).map((n) => n.content ?? '').join('\n');
  const buttonIds = (res: TestInteractionResponse) =>
    flattenV2(res.v2Components).filter((n) => n.type === 'button').map((n) => n.customId);

  test('opens on the status, with every control as a button', async () => {
    const res = await openCommand('settings', ctx);
    expect(text(res)).toMatch(/Relay: `/);
    expect(text(res)).toMatch(/Linked members: \d+/);
    expect(text(res)).toMatch(/Built for relay /);
    expect(buttonIds(res)).toEqual(expect.arrayContaining([
      'settings:connect', 'settings:world', 'settings:channels', 'settings:players',
      'settings:streaming', 'settings:whispersync', 'settings:hpalert',
    ]));
  });

  test('a server with no relay yet gets one line and the Connect button alone', async () => {
    // A guild id that no row exists for. The request carries no Foundry user, so the test
    // endpoint writes no link either, and opening the panel writes nothing of its own.
    const fresh: Ctx = { guildId: '999999999999999999', userId: c.userId, gm: true };
    const res = await openCommand('settings', fresh);
    expect(text(res)).toMatch(/This server is not connected to a Foundry world yet\./);
    expect(buttonIds(res)).toEqual(['settings:connect']);
  });

  test('Set channels offers channel entity selects', async () => {
    const res = await clickButton('settings:channels', ctx);
    expect(findComponent(res, 'settings:chan:roll')).toBeDefined();
  });

  test('Manage players: a member picker, then Link with a Foundry user picker, then Unlink', async () => {
    const res = await clickButton('settings:players', ctx);
    expect(findComponent(res, 'settings:player')).toBeDefined();

    // An id that no Discord account has, thus the test changes the link of no real member.
    const member = '100000000000000001';
    const actions = await selectMenu('settings:player', [member], ctx);
    expect(findComponent(actions, `settings:plink:${member}`)).toBeDefined();
    expect(findComponent(actions, `settings:punlink:${member}`)).toBeDefined();

    // Link opens no modal. It shows a select of the Foundry users with a player role.
    const opened = await clickButton(`settings:plink:${member}`, ctx);
    expect(opened.modalId).toBeNull();
    const picker = findComponent(opened, `settings:plinkuser:${member}`);
    expect(picker).toBeDefined();
    const foundryUser = (picker?.options ?? [])[0]?.value;
    expect(foundryUser).toBeTruthy();

    // The bot refuses a Foundry user that a different member holds, for example the player
    // of the other suites. The link step gives the two answers.
    const linked = await selectMenu(picker!.customId, [foundryUser!], ctx);
    expect(['Linked', 'Link failed']).toContain(linked.embeds[0]?.title);

    // Unlink removes the row, thus the fake member does not hold the Foundry user after the run.
    const unlinked = await clickButton(`settings:punlink:${member}`, ctx);
    expect(unlinked.embeds[0]?.title).toBe(linked.embeds[0]?.title === 'Linked' ? 'User unlinked' : 'No link');
  });

  test('Connect to relay opens a relay URL modal', async () => {
    const res = await clickButton('settings:connect', ctx);
    expect(res.modalId).toBe('settings:connect');
  });

  test('Whisper sync flips, and the panel shows the new state on the button', async () => {
    const before = findV2Component(await openCommand('settings', ctx), 'settings:whispersync')?.label;
    const flipped = await clickButton('settings:whispersync', ctx);
    expect(findV2Component(flipped, 'settings:whispersync')?.label).not.toBe(before);
    const back = await clickButton('settings:whispersync', ctx);
    expect(findV2Component(back, 'settings:whispersync')?.label).toBe(before);
  });

  test('Streaming flips, or names the step that it needs first', async () => {
    const before = findV2Component(await openCommand('settings', ctx), 'settings:streaming')?.label;
    const flipped = await clickButton('settings:streaming', ctx);
    if (flipped.embeds.length > 0) {
      expect(JSON.stringify(flipped.embeds)).toMatch(/Set channels|Choose world/);
      return;
    }
    expect(findV2Component(flipped, 'settings:streaming')?.label).not.toBe(before);
    const back = await clickButton('settings:streaming', ctx);
    expect(findV2Component(back, 'settings:streaming')?.label).toBe(before);
  });

  // ------------------------------------------------------- the action option

  test('the action option runs a bot setting, the same way the button does', async () => {
    const byOption = await runAction('settings', 'settings:channels', ctx);
    expect(findComponent(byOption, 'settings:chan:roll')).toBeDefined();

    const byButton = await clickButton('settings:channels', ctx);
    expect(findComponent(byButton, 'settings:chan:roll')).toBeDefined();
  });

  test('the label the user typed reaches the same bot setting as the id', async () => {
    const res = await runAction('settings', 'Set channels', ctx);
    expect(findComponent(res, 'settings:chan:roll')).toBeDefined();
  });

  test('a bot setting that needs input opens its modal from the command', async () => {
    const res = await runAction('settings', 'settings:hpalert', ctx);
    // The id of a modal that a command opened has the mark `!cmd`, because its answer is a
    // new message and not an edit of a panel.
    expect(res.modalId).toBe('settings:hpalert!cmd');
  });

  test('/do reaches a bot setting as well', async () => {
    const res = await runDo('settings:channels', ctx);
    expect(findComponent(res, 'settings:chan:roll')).toBeDefined();
  });

  test('a Foundry GM with no Manage Server permission cannot reach a bot setting by naming it', async () => {
    // The Foundry user of this member is a GM. Only the Discord permission is absent.
    const player: Ctx = { ...ctx, gm: false };
    expect(JSON.stringify((await runAction('settings', 'settings:channels', player)).embeds))
      .toMatch(/No action of/);
    expect(JSON.stringify((await runDo('settings:channels', player)).embeds))
      .toMatch(/No action matches/);
    // The panel is not the boundary either. A replayed button is refused again.
    const replayed = await clickButton('settings:channels', player);
    expect(replayed.messages.join(' ') + JSON.stringify(replayed.embeds))
      .toMatch(/Manage Server permission/);
  });

  test('a member with neither level is refused', async () => {
    const res = await openCommand('settings', playerCtx());
    expect(res.messages.join(' ') + JSON.stringify(res.embeds))
      .toMatch(/Only a server admin or a Foundry GM can open `\/settings`\./);
  });
});
