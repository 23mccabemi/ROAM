import { useState, useEffect } from 'react';
import CompassHeading from 'react-native-compass-heading';

// v2 of react-native-compass-heading passes `{ heading, accuracy }`; v1 passed
// `{ trueHeading, magneticHeading }`. Read whichever is present — destructuring
// only the v1 fields silently returned 0 forever on v2.
interface CompassData {
  heading?: number;
  trueHeading?: number;
  magneticHeading?: number;
}

export function useHeading(): number {
  const [heading, setHeading] = useState(0);

  useEffect(() => {
    try {
      CompassHeading.start(3, (data: CompassData | number) => {
        // Some versions pass the bare number
        if (typeof data === 'number') {
          setHeading(data);
          return;
        }
        const h = data.heading ?? data.trueHeading ?? data.magneticHeading;
        if (typeof h === 'number' && !isNaN(h)) setHeading(h);
      });
    } catch {
      // Compass unavailable on this device
    }
    return () => {
      try { CompassHeading.stop(); } catch { /* ignore */ }
    };
  }, []);

  return heading;
}
