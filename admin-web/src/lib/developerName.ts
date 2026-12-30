export function developerName(value?: string | null): string {
  const name = value?.trim();
  return name && !name.includes("@") ? name : "Developer";
}
