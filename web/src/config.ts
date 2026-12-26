/** Settings that differ between environments. The web server writes them, so one build fits all. */
export interface Config {
  /** The key of a tenant with sample data that anybody may use, or empty. */
  sampleKey: string;
}

export async function loadConfig(): Promise<Config> {
  const response = await fetch('/config.json');
  if (!response.ok) throw new Error(`The settings could not be loaded (${response.status}).`);
  const { sampleKey } = (await response.json()) as Partial<Config>;
  return { sampleKey: sampleKey ?? '' };
}
