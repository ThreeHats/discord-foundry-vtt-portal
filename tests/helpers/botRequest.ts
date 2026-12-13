import axios from 'axios';

export const BOT_URL = process.env.BOT_URL || 'http://localhost:8090';

export interface TestInteractionRequest {
  command?: string;
  guildId: string;
  userId: string;
  gm?: boolean;
  foundryUserId?: string;
  options?: Record<string, string>;
  componentId?: string;
  selectValues?: string[];
  modalId?: string;
  modalValues?: Record<string, string>;
  /** Every value of a modal multi select, by field name. */
  modalMultiValues?: Record<string, string[]>;
  /** The text typed into the action option. The answer then holds the autocomplete choices. */
  autocomplete?: string;
}

export interface FieldData {
  name: string;
  value: string;
  inline: boolean;
}

export interface EmbedData {
  title: string | null;
  description: string | null;
  color: number | null;
  fields: FieldData[];
}

export interface ComponentOption {
  label: string;
  value: string;
}

export interface ComponentData {
  type: 'button' | 'select' | 'entityselect';
  customId: string;
  label?: string | null;
  placeholder?: string | null;
  options?: ComponentOption[] | null;
}

/**
 * One node of a Components V2 tree. A container and a section hold children. A text
 * display holds content. A button and a select keep the fields of ComponentData.
 */
export interface V2ComponentData {
  type: string;
  customId?: string | null;
  label?: string | null;
  placeholder?: string | null;
  options?: ComponentOption[] | null;
  content?: string | null;
  uniqueId?: number | null;
  children?: V2ComponentData[] | null;
}

export interface TestInteractionResponse {
  embeds: EmbedData[];
  messages: string[];
  files: string[];
  components: ComponentData[];
  /** The Components V2 tree. It stays empty while a handler uses embeds. */
  v2Components: V2ComponentData[];
  modalId: string | null;
  /** The autocomplete choices, for a request that carries the typed text. */
  choices?: { name: string; value: string }[] | null;
}

export async function interact(req: TestInteractionRequest): Promise<TestInteractionResponse> {
  const resp = await axios.post<TestInteractionResponse>(
    `${BOT_URL}/test/interact`,
    req,
    { validateStatus: () => true }
  );
  return resp.data;
}

export type Ctx = { guildId: string; userId: string; foundryUserId?: string; gm?: boolean };

/** Open a hub (or run a one-shot command). */
export function openCommand(command: string, ctx: Ctx, extra: Partial<TestInteractionRequest> = {}) {
  return interact({ command, ...ctx, ...extra });
}

/** Click a button by customId. */
export function clickButton(componentId: string, ctx: Ctx) {
  return interact({ componentId, ...ctx });
}

/** Pick one or more values from a select menu (string or entity). */
export function selectMenu(componentId: string, values: string[], ctx: Ctx) {
  return interact({ componentId, selectValues: values, ...ctx });
}

/** Submit a modal by its customId with field values, and with multi select values. */
export function submitModal(
  modalId: string,
  values: Record<string, string>,
  ctx: Ctx,
  multiValues?: Record<string, string[]>
) {
  return interact({ modalId, modalValues: values, modalMultiValues: multiValues, ...ctx });
}

/** Find a component by customId prefix. */
export function findComponent(res: TestInteractionResponse, customIdPrefix: string): ComponentData | undefined {
  return res.components.find((c) => c.customId.startsWith(customIdPrefix));
}

/** Walk a Components V2 tree and give every node in order. */
export function flattenV2(nodes: V2ComponentData[] | undefined): V2ComponentData[] {
  const out: V2ComponentData[] = [];
  for (const node of nodes ?? []) {
    out.push(node);
    out.push(...flattenV2(node.children ?? undefined));
  }
  return out;
}

/** Find a node of a Components V2 tree by customId prefix. */
export function findV2Component(
  res: TestInteractionResponse,
  customIdPrefix: string
): V2ComponentData | undefined {
  return flattenV2(res.v2Components).find((c) => c.customId?.startsWith(customIdPrefix));
}

/** Every container of a Components V2 answer. A hub landing screen holds exactly one. */
export function containers(res: TestInteractionResponse): V2ComponentData[] {
  return (res.v2Components ?? []).filter((c) => c.type === 'container');
}

/** Every markdown heading of a Components V2 answer, in tree order. */
export function headings(res: TestInteractionResponse): string[] {
  const out: string[] = [];
  for (const node of flattenV2(res.v2Components)) {
    for (const line of (node.content ?? '').split('\n')) {
      if (line.startsWith('#')) out.push(line.trim());
    }
  }
  return out;
}

/**
 * Asserts the shape that every hub landing screen holds: one container, one heading, and
 * one select that reaches the other actions of the hub.
 */
export function expectOneLandingPanel(res: TestInteractionResponse): void {
  expect(containers(res)).toHaveLength(1);
  expect(headings(res)).toHaveLength(1);
  expect(findV2Component(res, 'menu:grp')).toBeDefined();
  const text = flattenV2(res.v2Components)
    .map((c) => c.content ?? '')
    .join('\n');
  expect(text).not.toMatch(/Page 1 of 1/);
}

/** Run /do with one action, as Discord sends it when the user picks a row of the list. */
export function runDo(action: string, ctx: Ctx) {
  return interact({ command: 'do', options: { action }, ...ctx });
}

/**
 * Run a hub command with its action option, as Discord sends it when the user picks a row.
 *
 * The value is a capability id or a local action id such as `settings:channels`.
 */
export function runAction(command: string, action: string, ctx: Ctx) {
  return interact({ command, options: { action }, ...ctx });
}

/** The autocomplete list of the action option of a command, for the text typed so far. */
export async function autocomplete(command: string, typed: string, ctx: Ctx) {
  const res = await interact({ command, autocomplete: typed, ...ctx });
  return res.choices ?? [];
}
