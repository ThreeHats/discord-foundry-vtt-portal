import { openCommand, selectMenu, findV2Component, flattenV2, expectOneLandingPanel, Ctx } from '../helpers/botRequest';
import { testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /world runs on the menu engine. Every control carries a `menu:<action>:<token>` id, and
 * the token names the panel. A step therefore reads the id out of the answer of the step
 * before it, and no id is hard coded except the `menu:` prefixes.
 */
liveDescribe('/world hub', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId, gm: true };

  /** The id of the first control of one kind, or a failed test. */
  async function idOf(res: Awaited<ReturnType<typeof openCommand>>, prefix: string): Promise<string> {
    const found = findV2Component(res, prefix);
    expect(found).toBeDefined();
    return found!.customId!;
  }

  test('opens as one panel with a group select and a close button', async () => {
    const res = await openCommand('world', ctx);
    expectOneLandingPanel(res);
    const groups = findV2Component(res, 'menu:grp');
    expect(groups).toBeDefined();
    expect(groups?.type).toBe('select');
    expect((groups?.options ?? []).length).toBeGreaterThan(0);
    expect(findV2Component(res, 'menu:close')).toBeDefined();
  });

  test('the block draws the controls of the bot above the quick buttons', async () => {
    const res = await openCommand('world', ctx);
    for (const id of ['world:sceneview', 'world:qe:rename', 'world:qe:image', 'world:mapscene',
      'world:qe:owner', 'world:pause']) {
      expect(findV2Component(res, id)).toBeDefined();
    }
  });

  test('a group opens the action list of that group', async () => {
    const panel = await openCommand('world', ctx);
    const res = await selectMenu(await idOf(panel, 'menu:grp'), ['Scenes'], ctx);
    const actions = findV2Component(res, 'menu:cap');
    expect(actions).toBeDefined();
    expect((actions?.options ?? []).map((o) => o.value)).toContain('get_scene');
    expect(findV2Component(res, 'menu:back')).toBeDefined();
  });

  test('an action whose first value comes from a list opens the picker of that value', async () => {
    const panel = await openCommand('world', ctx);
    const group = await selectMenu(await idOf(panel, 'menu:grp'), ['Scenes'], ctx);
    const res = await selectMenu(await idOf(group, 'menu:cap'), ['post_switch_scene'], ctx);
    const text = flattenV2(res.v2Components)
      .map((n) => n.content ?? '')
      .join('\n');
    expect(text).toContain('Scene');
    expect(findV2Component(res, 'menu:back')).toBeDefined();
    // The value can also be typed, for a list that does not hold the entry.
    expect(findV2Component(res, 'menu:type')).toBeDefined();
  });

  test('a picker pages the whole list and states the total', async () => {
    const panel = await openCommand('world', ctx);
    const group = await selectMenu(await idOf(panel, 'menu:grp'), ['Scenes'], ctx);
    const res = await selectMenu(await idOf(group, 'menu:cap'), ['post_switch_scene'], ctx);

    const text = flattenV2(res.v2Components)
      .map((n) => n.content ?? '')
      .join('\n');
    // A world with scenes gives a page indicator. An empty world says so instead.
    expect(text).toMatch(/Page 1 of \d+|The list holds no entry/);
    const select = findV2Component(res, 'menu:pick');
    if (select) {
      expect((select.options ?? []).length).toBeLessThanOrEqual(25);
    }
  });

  test('a read action runs and answers with an embed', async () => {
    const panel = await openCommand('world', ctx);
    const group = await selectMenu(await idOf(panel, 'menu:grp'), ['World'], ctx);
    // The action needs no input, thus the row runs it with no form screen.
    const res = await selectMenu(await idOf(group, 'menu:cap'), ['get_world_info'], ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
  });
});
