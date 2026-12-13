import {
  openCommand,
  selectMenu,
  clickButton,
  findV2Component,
  flattenV2,
  expectOneLandingPanel,
  autocomplete,
  Ctx,
} from '../helpers/botRequest';
import { testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /encounter runs on the menu engine. The panel is one Components V2 message: the live
 * encounter roster and its turn controls on top, the group list of the capability
 * registry below. The roster carries the ids of the hub (`encounter:…`) and the group list
 * carries `menu:…` ids, so a step reads the id it needs out of the answer before it.
 *
 * The suite does not end the encounter. Every turn move it makes it also moves back, so a
 * live world reads the same after the run as before it.
 */
liveDescribe('/encounter hub', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId, gm: true };

  /** Every line of text in the panel, joined. */
  function text(res: Awaited<ReturnType<typeof openCommand>>): string {
    return flattenV2(res.v2Components)
      .map((n) => n.content ?? '')
      .join('\n');
  }

  test('opens as one panel with the live view above the other actions', async () => {
    const res = await openCommand('encounter', ctx);
    expectOneLandingPanel(res);
    // The bespoke view: either the two start controls, or the roster with its turn controls.
    const start = findV2Component(res, 'encounter:start');
    const next = findV2Component(res, 'encounter:next');
    expect(start || next).toBeDefined();
    // The menu engine draws the group list of the encounter hub under it.
    const groups = findV2Component(res, 'menu:grp');
    expect(groups).toBeDefined();
    expect((groups?.options ?? []).length).toBeGreaterThan(0);
  });

  test('a running encounter shows the round, the roster, the combatant select and the turn controls', async () => {
    const res = await openCommand('encounter', ctx);
    if (!findV2Component(res, 'encounter:next')) return; // no encounter in this world
    expect(text(res)).toMatch(/### Encounter/);
    for (const id of ['encounter:back', 'encounter:refresh', 'encounter:end']) {
      expect(findV2Component(res, id)).toBeDefined();
    }
    expect(findV2Component(res, 'encounter:damage')).toBeUndefined();
    const combatants = findV2Component(res, 'encounter:cb:');
    if (combatants) expect(combatants.placeholder).toBe('Combatant: Damage / Heal, initiative, remove…');
  });

  test('the panel shows the targets of the user above a select of the scene tokens', async () => {
    const res = await openCommand('encounter', ctx);
    const select = findV2Component(res, 'encounter:targets:');
    if (select) {
      expect(text(res)).toMatch(/Targets: /);
      expect(select.placeholder).toBe('Target…');
    } else {
      expect(text(res)).toMatch(/No token of this scene is visible to you\.|could not read your targets/);
    }
  });

  test('Next turn moves the marker, and Previous turn puts it back', async () => {
    const panel = await openCommand('encounter', ctx);
    const next = findV2Component(panel, 'encounter:next');
    if (!next) return;
    const before = text(panel);

    const forward = await clickButton(next.customId!, ctx);
    // The panel is edited in place: the roster and the controls are still there.
    expect(findV2Component(forward, 'encounter:next')).toBeDefined();
    expect(text(forward)).toMatch(/### Encounter/);

    const back = findV2Component(forward, 'encounter:back');
    expect(back).toBeDefined();
    const restored = await clickButton(back!.customId!, ctx);
    expect(text(restored)).toBe(before);
  });

  test('Refresh redraws the panel without changing the encounter', async () => {
    const panel = await openCommand('encounter', ctx);
    const refresh = findV2Component(panel, 'encounter:refresh');
    if (!refresh) return;
    const res = await clickButton(refresh.customId!, ctx);
    expect(text(res)).toBe(text(panel));
  });

  test('End encounter asks first, and Keep it leaves the encounter as it was', async () => {
    const panel = await openCommand('encounter', ctx);
    const end = findV2Component(panel, 'encounter:end');
    if (!end) return;

    const asked = await clickButton(end.customId!, ctx);
    expect(text(asked)).toMatch(/End this encounter\?/);
    expect(findV2Component(asked, `${end.customId}:yes`)).toBeDefined();
    expect(findV2Component(asked, 'encounter:next')).toBeUndefined();

    const keep = findV2Component(asked, 'encounter:refresh');
    expect(keep?.label).toBe('Keep it');
    const kept = await clickButton(keep!.customId!, ctx);
    expect(text(kept)).toBe(text(panel));
  });

  test('a group opens the registry actions, and Back brings the roster back', async () => {
    const panel = await openCommand('encounter', ctx);
    const groups = findV2Component(panel, 'menu:grp');
    expect(groups).toBeDefined();
    const group = (groups!.options ?? [])[0]?.value;
    expect(group).toBeDefined();

    const list = await selectMenu(groups!.customId!, [group!], ctx);
    expect(findV2Component(list, 'menu:cap')).toBeDefined();
    // A deeper screen fills the message on its own, so it drops the live view.
    expect(findV2Component(list, 'encounter:next')).toBeUndefined();

    const back = findV2Component(list, 'menu:back');
    expect(back).toBeDefined();
    const home = await clickButton(back!.customId!, ctx);
    expect(findV2Component(home, 'menu:grp')).toBeDefined();
    if (findV2Component(panel, 'encounter:next')) {
      expect(findV2Component(home, 'encounter:next')).toBeDefined();
    }
  });

  test('the action option offers each turn control once', async () => {
    const rows = await autocomplete('encounter', 'next turn', ctx);
    expect(rows.map((r) => r.value)).toEqual(['encounter:next']);
  });
});
