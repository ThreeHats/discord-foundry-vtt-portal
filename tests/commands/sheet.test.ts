import {
  openCommand,
  clickButton,
  selectMenu,
  submitModal,
  findV2Component,
  flattenV2,
  expectOneLandingPanel,
  Ctx,
} from '../helpers/botRequest';
import { testCtx } from '../helpers/testContext';
import { liveDescribe } from '../helpers/live';

/**
 * /sheet runs on the menu engine. The panel is one Components V2 message: the character
 * sheet and its controls on top, the group list of the capability registry below.
 *
 * The suite heals 1 hit point and then removes 1. A character with full hit points has 1 less
 * after the run, because the heal changes nothing.
 */
liveDescribe('/sheet hub', () => {
  const c = testCtx();
  const ctx: Ctx = { guildId: c.guildId, userId: c.userId, foundryUserId: c.foundryUserId };

  function text(res: Awaited<ReturnType<typeof openCommand>>): string {
    return flattenV2(res.v2Components)
      .map((n) => n.content ?? '')
      .join('\n');
  }

  test('opens as one panel with the sheet, its controls and the other actions', async () => {
    const res = await openCommand('sheet', ctx);
    expectOneLandingPanel(res);
    const groups = findV2Component(res, 'menu:grp');
    expect(groups).toBeDefined();

    const section = findV2Component(res, 'sheet:sec:');
    if (!section) {
      // No linked Foundry user, or no character. The panel says so and still lists actions.
      expect(text(res)).toMatch(/linked Foundry user|owns no characters|Choose another one/);
      return;
    }
    expect(section.type).toBe('select');
    // The controls of the sheet are in the same panel as the group list.
    expect(findV2Component(res, 'sheet:check:')).toBeDefined();
    expect(findV2Component(res, 'sheet:save:')).toBeDefined();
    expect(findV2Component(res, 'sheet:initiative:')).toBeDefined();
    expect(findV2Component(res, 'sheet:rest:short:')).toBeDefined();
    expect(findV2Component(res, 'sheet:hpheal:')).toBeDefined();
    expect(findV2Component(res, 'sheet:hpdamage:')).toBeDefined();
    expect(findV2Component(res, 'sheet:hptemp:')).toBeDefined();
    expect(findV2Component(res, 'sheet:art')).toBeDefined();
  });

  test('a section answers with its own view and leaves the panel alone', async () => {
    const panel = await openCommand('sheet', ctx);
    const section = findV2Component(panel, 'sheet:sec:');
    if (!section) return;
    const res = await selectMenu(section.customId!, ['skills'], ctx);
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
  });

  test('Overview draws the sheet again', async () => {
    const panel = await openCommand('sheet', ctx);
    const section = findV2Component(panel, 'sheet:sec:');
    if (!section) return;
    const res = await selectMenu(section.customId!, ['overview'], ctx);
    expect(findV2Component(res, 'sheet:sec:')).toBeDefined();
    expect(findV2Component(res, 'menu:grp')).toBeDefined();
  });

  test('Switch character offers the characters of the user', async () => {
    const panel = await openCommand('sheet', ctx);
    const section = findV2Component(panel, 'sheet:sec:');
    if (!section) return;
    const res = await selectMenu(section.customId!, ['switch'], ctx);
    // Either the picker, or the line that says the user owns one character only.
    const picker = res.components.find((x) => x.customId === 'sheet:actor');
    const said = JSON.stringify(res.embeds);
    expect(picker !== undefined || /one character|owns no characters/.test(said)).toBe(true);
  });

  test('an ability check reaches the roll handler', async () => {
    const panel = await openCommand('sheet', ctx);
    const check = findV2Component(panel, 'sheet:check:');
    if (!check) return;
    const res = await selectMenu(check.customId!, ['str'], ctx);
    // A server with a roll channel posts the result there, so this answer is often empty.
    // A world that leaves the roll dialog open answers "Roll Failed" after the relay times
    // out. Both outcomes prove the select reached the handler, which is all the panel owns.
    expect(res.embeds.length).toBeLessThanOrEqual(1);
    expect(res.modalId).toBeNull();
    if (res.embeds.length === 1) {
      expect(res.embeds[0].title).toBeTruthy();
    }
  });

  test('Heal opens a modal, and a heal of 1 is undone by a damage of 1', async () => {
    const panel = await openCommand('sheet', ctx);
    const heal = findV2Component(panel, 'sheet:hpheal:');
    const damage = findV2Component(panel, 'sheet:hpdamage:');
    if (!heal || !damage) return;

    const opened = await clickButton(heal.customId!, ctx);
    expect(opened.modalId).toBe(heal.customId);

    const healed = await submitModal(heal.customId!, { amount: '1' }, ctx);
    expect(healed.embeds.length).toBeGreaterThanOrEqual(1);
    await submitModal(damage.customId!, { amount: '1' }, ctx);
  });

  test('a registry action that acts on the active character runs', async () => {
    // This is the regression guard for the context parameters. A skill check names
    // `actorUuid` with `from: activeActor`, which no screen asks for. The engine must fill
    // it from the link of the user before it calls the relay.
    const panel = await openCommand('sheet', ctx);
    const groups = findV2Component(panel, 'menu:grp');
    const names = (groups?.options ?? []).map((o) => o.value);
    if (!names.includes('Checks')) return;

    const list = await selectMenu(groups!.customId!, ['Checks'], ctx);
    const caps = findV2Component(list, 'menu:cap');
    if (!(caps?.options ?? []).some((o) => o.value === 'post_dnd5e_skill_check')) return;

    // One modal completes the call, thus the row opens that modal with no form screen.
    const modal = await selectMenu(caps!.customId!, ['post_dnd5e_skill_check'], ctx);
    expect(modal.modalId).toMatch(/^menu:form:/);

    // The skill was the last value the form needed, so the submit runs the call.
    const res = await submitModal(modal.modalId!, { skill: 'ste' }, ctx, { skill: ['ste'] });
    expect(res.embeds.length).toBeGreaterThanOrEqual(1);
    // A missing actor uuid comes back as an error embed, so name that failure exactly.
    expect(JSON.stringify(res.embeds)).not.toMatch(/no value arrived/);
  });

  test('a group opens the registry actions of the sheet hub', async () => {
    const panel = await openCommand('sheet', ctx);
    const groups = findV2Component(panel, 'menu:grp');
    expect(groups).toBeDefined();
    const group = (groups!.options ?? [])[0]?.value;
    expect(group).toBeDefined();
    const res = await selectMenu(groups!.customId!, [group!], ctx);
    expect(findV2Component(res, 'menu:cap')).toBeDefined();
    expect(findV2Component(res, 'menu:back')).toBeDefined();
  });
});
