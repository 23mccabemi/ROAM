const EARTH_RADIUS_M = 6_371_000;

export interface Coords {
  lat: number;
  lon: number;
}

export function haversineDistance(
  lat1: number, lon1: number,
  lat2: number, lon2: number,
): number {
  const dLat = (lat2 - lat1) * (Math.PI / 180);
  const dLon = (lon2 - lon1) * (Math.PI / 180);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(lat1 * (Math.PI / 180)) *
    Math.cos(lat2 * (Math.PI / 180)) *
    Math.sin(dLon / 2) ** 2;
  return EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

export function shouldTransmitLocation(current: Coords, lastSent: Coords): boolean {
  return haversineDistance(current.lat, current.lon, lastSent.lat, lastSent.lon) >
    // Import avoids circular deps — inline the constant here
    6; // DEADZONE_METERS
}
