/** The signs of the identity: solid plots, cut by a lane. */
const SIGNS = {
  'no-path': 'M2 2H22V22H2V13.5H13V10.5H2Z',
  relationship: 'M2 2H11V10.5H2ZM13 6H22V10.5H13ZM2 13.5H11V18H2ZM13 13.5H22V22H13Z',
  union: 'M2 2H22V10.5H11.38L9.5 5.5H2ZM2 8.5H7.23L8.54 12L7.23 15.5H2ZM2 22H22V13.5H11.38L9.5 18.5H2Z',
  exclusion: 'M2 2H22V9H9V22H2ZM12 12H22V22H12Z',
  parent: 'M2 2H22V16H14.53L10.4 5H2ZM2 8H8.13L12.25 19H22V22H2Z',
  schema: 'M2 2H12L13.69 6.5H2ZM2 9.75H15L16.69 14.25H2ZM2 17.5H18L19.69 22H2Z',
  watch:
    'M2 2H22V7.5H2ZM2 16.5H22V22H2ZM2 10.5H6.5V13.5H2ZM9.75 10.5H14.25V13.5H9.75ZM17.5 10.5H22V13.5H17.5Z',
};

export type SignName = keyof typeof SIGNS;

export function Sign({ name, size = 24 }: { name: SignName; size?: number }) {
  return (
    <svg aria-hidden="true" width={size} height={size} viewBox="0 0 24 24" fill="var(--forest)">
      <path d={SIGNS[name]} />
    </svg>
  );
}
