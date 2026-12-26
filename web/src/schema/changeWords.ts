import type { countChanges } from '../model/schema';

const WORDS = ['No', 'One', 'Two', 'Three', 'Four', 'Five', 'Six', 'Seven', 'Eight', 'Nine', 'Ten'];

/** "Two parts are added in version 4. Nothing is removed." */
export function changeWords({ added, removed }: ReturnType<typeof countChanges>, version: number): string {
  const parts = (number: number) => `${WORDS[number] ?? number} ${number === 1 ? 'part is' : 'parts are'}`;
  if (added === 0 && removed === 0) return `Nothing differs in version ${version}.`;
  if (added === 0) return `${parts(removed)} removed in version ${version}. Nothing is added.`;
  return `${parts(added)} added in version ${version}. ${removed === 0 ? 'Nothing is' : parts(removed)} removed.`;
}
