import type { ComponentProps } from 'react';
import { findType, type Type } from '../model/schema';

interface Props extends Omit<ComponentProps<'select'>, 'onChange' | 'value'> {
  types: Type[];
  /** The type of the resource that is asked about. */
  type: string;
  value: string;
  onChange: (permission: string) => void;
}

/** What can be asked about a type: its permissions, and its relations, which the service answers as well. */
export function PermissionSelect({ types, type, value, onChange, ...rest }: Props) {
  const members = findType(types, type)?.members ?? [];
  const names = (kind: 'permission' | 'relation') =>
    members
      .filter((member) => member.kind === kind)
      .map(({ name }) => (
        <option key={name} value={name}>
          {name}
        </option>
      ));
  return (
    <select
      {...rest}
      value={value}
      onChange={(event) => {
        onChange(event.target.value);
      }}
    >
      {value === '' && <option value="">Choose</option>}
      {/* Something that the schema does not know can still come from an address. The service explains it. */}
      {value !== '' && !members.some(({ name }) => name === value) && <option value={value}>{value}</option>}
      <optgroup label="Permissions">{names('permission')}</optgroup>
      <optgroup label="Relations">{names('relation')}</optgroup>
    </select>
  );
}

/** Keeps the chosen name while the type has it, and otherwise takes the first permission of the type. */
export function fittingPermission(types: Type[], type: string, chosen: string): string {
  const members = findType(types, type)?.members;
  if (!members || members.some(({ name }) => name === chosen)) return chosen;
  return members.find(({ kind }) => kind === 'permission')?.name ?? '';
}
