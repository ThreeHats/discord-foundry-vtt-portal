import {
  runDo,
  submitModal,
  selectMenu,
  findV2Component,
  flattenV2,
  containers,
  Ctx,
} from '../helpers/botRequest';
import { playerCtx, testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /do is the shortcut past the hubs. The user types a few letters, Discord shows the
 * matching actions, and the chosen action opens with no hub screen and no group screen in
 * the way.
 *
 * Discord sends the operationId when the user picks a row of the list, and the raw text
 * when the user types their own. Both forms are covered here.
 *
 * This suite does not read the autocomplete list. CapabilitySearchTest proves the ranking and
 * the choice building, and the encounter suite reads one list through the test endpoint.
 *
 * Every action this suite runs reads the world. None of them changes it.
 */
liveDescribe('/do', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId, gm: true };

  function text(res: { v2Components?: unknown }): string {
    return flattenV2((res as { v2Components?: never[] }).v2Components)
      .map((n) => n.content ?? '')
      .join('\n');
  }

  test('an action that needs no input runs on the command itself', async () => {
    const res = await runDo('get_world_info', ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
    // The title of the card is the title of the world, thus the fields identify the card.
    expect(res.embeds[0].fields.map((f) => f.name)).toContain('Game system');
    expect(res.modalId).toBeNull();
  });

  test('the text the user typed reaches the same action as the id', async () => {
    const res = await runDo('World information', ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
    expect(res.embeds[0].fields.map((f) => f.name)).toContain('Game system');
  });

  test('an action that needs a form opens that form as the answer to the command', async () => {
    const opened = await runDo('get_search', ctx);
    // A command opened this modal, so its answer is a new message and not a panel edit.
    expect(opened.modalId).toMatch(/^menu:cform:/);

    const res = await submitModal(opened.modalId!, { query: 'a', limit: '3' }, ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
    expect(res.embeds[0].title).toBe('Search the world');
  });

  test('an action that needs a picker opens the picker, and the choice runs it', async () => {
    const opened = await runDo('get_tables_tableId', ctx);
    expect(containers(opened)).toHaveLength(1);
    const picker = findV2Component(opened, 'menu:pick');
    if (!picker) {
      expect(text(opened)).toMatch(/holds no entry/);
      return;
    }
    const first = (picker.options ?? [])[0]?.value;
    expect(first).toBeDefined();

    const res = await selectMenu(picker.customId!, [first!], ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
  });

  test('a destructive action asks for a confirmation instead of running', async () => {
    const opened = await runDo('delete_scene', ctx);
    const picker = findV2Component(opened, 'menu:pick');
    if (!picker) {
      expect(text(opened)).toMatch(/holds no entry/);
      return;
    }
    const first = (picker.options ?? [])[0]?.value;
    expect(first).toBeDefined();

    const res = await selectMenu(picker.customId!, [first!], ctx);
    expect(res.embeds.length).toBe(0);
    expect(text(res)).toMatch(/cannot be undone/);
    const run = findV2Component(res, 'menu:run');
    expect(run).toBeDefined();
  });

  test('a player cannot reach a GM action by naming it', async () => {
    const res = await runDo('delete_scene', playerCtx());
    expect(findV2Component(res, 'menu:pick')).toBeUndefined();
    expect(findV2Component(res, 'menu:run')).toBeUndefined();
    // The text names a GM action, thus the bot gives the cause and not "No action matches".
    expect(res.embeds[0]?.title).toBe('Not a GM');
    expect(res.embeds[0]?.description ?? '').toContain('**Delete a scene** needs a link to a Foundry user');
  });

  test('text that matches nothing names some close actions', async () => {
    const res = await runDo('zzzz not a thing', ctx);
    expect(JSON.stringify(res.embeds)).toMatch(/No action matches/);
  });
});
