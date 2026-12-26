/** One server-sent event. */
export interface ServerEvent {
  name: string;
  id: string | null;
  data: string;
}

/** Takes text in any pieces and gives back the events that are complete with it. */
export function createParser(): (chunk: string) => ServerEvent[] {
  let rest = '';
  let name = '';
  let id: string | null = null;
  let data: string[] = [];

  const line = (text: string): ServerEvent | null => {
    if (text === '') {
      const event = data.length === 0 ? null : { name: name || 'message', id, data: data.join('\n') };
      name = '';
      data = [];
      return event;
    }
    const colon = text.indexOf(':');
    const field = colon < 0 ? text : text.slice(0, colon);
    const value = colon < 0 ? '' : text.slice(colon + 1).replace(/^ /, '');
    // Everything else, such as a comment that keeps the connection open, means nothing here.
    if (field === 'event') name = value;
    else if (field === 'id') id = value;
    else if (field === 'data') data.push(value);
    return null;
  };

  return (chunk) => {
    // A carriage return at the end may belong to a line feed that is still on its way.
    const lines = (rest + chunk).split(/\r\n|\n|\r(?!$)/);
    rest = lines.pop() ?? '';
    return lines.map(line).filter((event) => event !== null);
  };
}
