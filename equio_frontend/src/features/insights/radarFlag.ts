export function isSpendingRadarEnabled(): boolean {
  return import.meta.env.VITE_SPENDING_RADAR_ENABLED === 'true';
}
