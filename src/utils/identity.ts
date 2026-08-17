export const IDENTITY_COLORS = [
  '#7C3AED', '#2563EB', '#059669', '#D97706',
  '#DC2626', '#DB2777', '#0891B2', '#65A30D',
];

export function colorFromNodeId(nodeNum: number): string {
  return IDENTITY_COLORS[nodeNum % IDENTITY_COLORS.length]!;
}

export function initialsFrom(name: string): string {
  const trimmed = name.trim();
  if (!trimmed) return '?';
  return trimmed[0]!.toUpperCase();
}
