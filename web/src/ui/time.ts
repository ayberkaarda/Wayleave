/** Every time in the console is UTC, like in the service, so it can be compared with a log. */
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** "26 Dec 10:48:00", with the year when it is not the current one. */
export function formatTime(value: string | number, now = new Date()): string {
  const date = new Date(value);
  const day = `${date.getUTCDate()} ${MONTHS[date.getUTCMonth()] ?? ''}`;
  const year = date.getUTCFullYear() === now.getUTCFullYear() ? '' : ` ${date.getUTCFullYear()}`;
  return `${day}${year} ${date.toISOString().slice(11, 19)}`;
}

/** What a field for a date and a time contains, read as UTC. Null if it is not complete. */
export function parseTime(field: string): Date | null {
  const date = new Date(`${field}Z`);
  return field === '' || Number.isNaN(date.getTime()) ? null : date;
}
