import React from 'react';
import Svg, { Path, Circle, Rect, Line } from 'react-native-svg';

export type IconName =
  | 'send'
  | 'close'
  | 'menu'
  | 'status-dot'
  | 'check'
  | 'x-fail'
  | 'chevron-left'
  | 'chevron-right'
  | 'battery'
  | 'location'
  | 'center-map'
  | 'bell'
  | 'bell-off'
  | 'users'
  | 'clock'
  | 'alert'
  | 'chat'
  | 'map'
  | 'settings'
  | 'qr'
  | 'log-out'
  | 'search';

interface Props {
  name:   IconName;
  size?:  number;
  color?: string;
}

export default function Icon({ name, size = 20, color = '#fff' }: Props) {
  const vb = '0 0 24 24';
  const s  = { width: size, height: size };

  switch (name) {
    case 'send':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M22 2L11 13M22 2L15 22L11 13M22 2L2 9L11 13" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'close':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M18 6L6 18M6 6L18 18" stroke={color} strokeWidth={2.5} strokeLinecap="round" />
        </Svg>
      );
    case 'menu':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M4 6H20M4 12H20M4 18H20" stroke={color} strokeWidth={2} strokeLinecap="round" />
        </Svg>
      );
    case 'status-dot':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Circle cx={12} cy={12} r={4} fill={color} />
        </Svg>
      );
    case 'check':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M5 13L9 17L19 7" stroke={color} strokeWidth={2.5} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'x-fail':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M6 6L18 18M6 18L18 6" stroke={color} strokeWidth={2.5} strokeLinecap="round" />
        </Svg>
      );
    case 'chevron-left':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M15 6L9 12L15 18" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'chevron-right':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M9 6L15 12L9 18" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'battery':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Rect x={2} y={7} width={16} height={10} rx={2} stroke={color} strokeWidth={1.8} />
          <Path d="M18 10.5V13.5" stroke={color} strokeWidth={2} strokeLinecap="round" />
          <Rect x={3.5} y={8.5} width={9} height={7} rx={1} fill={color} />
        </Svg>
      );
    case 'location':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M12 2C8.69 2 6 4.69 6 8c0 5.25 6 14 6 14s6-8.75 6-14c0-3.31-2.69-6-6-6z" fill={color} />
          <Circle cx={12} cy={8} r={2.2} fill="rgba(0,0,0,0.35)" />
        </Svg>
      );
    case 'center-map':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Circle cx={12} cy={12} r={3} stroke={color} strokeWidth={2} />
          <Line x1={12} y1={2} x2={12} y2={6}  stroke={color} strokeWidth={2} strokeLinecap="round" />
          <Line x1={12} y1={18} x2={12} y2={22} stroke={color} strokeWidth={2} strokeLinecap="round" />
          <Line x1={2}  y1={12} x2={6}  y2={12} stroke={color} strokeWidth={2} strokeLinecap="round" />
          <Line x1={18} y1={12} x2={22} y2={12} stroke={color} strokeWidth={2} strokeLinecap="round" />
        </Svg>
      );
    case 'bell':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M18 8a6 6 0 00-12 0c0 7-3 9-3 9h18s-3-2-3-9" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Path d="M13.73 21a2 2 0 01-3.46 0" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'bell-off':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M6.26 6.26A5.86 5.86 0 006 8c0 7-3 9-3 9h14" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Path d="M18 8a6 6 0 00-9.33-5" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Path d="M13.73 21a2 2 0 01-3.46 0" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Line x1={2} y1={2} x2={22} y2={22} stroke={color} strokeWidth={2} strokeLinecap="round" />
        </Svg>
      );
    case 'users':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M17 21v-2a4 4 0 00-4-4H5a4 4 0 00-4 4v2" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Circle cx={9} cy={7} r={4} stroke={color} strokeWidth={2} />
          <Path d="M23 21v-2a4 4 0 00-3-3.87M16 3.13a4 4 0 010 7.75" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'clock':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Circle cx={12} cy={12} r={9} stroke={color} strokeWidth={2} />
          <Path d="M12 7v5l3.5 2" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'alert':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M10.29 3.86L1.82 18a2 2 0 001.71 3h16.94a2 2 0 001.71-3L13.71 3.86a2 2 0 00-3.42 0z" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Path d="M12 9v4" stroke={color} strokeWidth={2} strokeLinecap="round" />
          <Circle cx={12} cy={17} r={1} fill={color} />
        </Svg>
      );
    case 'chat':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M21 15a2 2 0 01-2 2H7l-4 4V5a2 2 0 012-2h14a2 2 0 012 2z" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'map':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M1 6v16l7-4 8 4 7-4V2l-7 4-8-4-7 4z" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Line x1={8} y1={2} x2={8} y2={18} stroke={color} strokeWidth={2} strokeLinecap="round" />
          <Line x1={16} y1={6} x2={16} y2={22} stroke={color} strokeWidth={2} strokeLinecap="round" />
        </Svg>
      );
    case 'settings':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Circle cx={12} cy={12} r={3} stroke={color} strokeWidth={2} />
          <Path d="M19.4 15a1.65 1.65 0 00.33 1.82l.06.06a2 2 0 010 2.83 2 2 0 01-2.83 0l-.06-.06a1.65 1.65 0 00-1.82-.33 1.65 1.65 0 00-1 1.51V21a2 2 0 01-4 0v-.09A1.65 1.65 0 009 19.4a1.65 1.65 0 00-1.82.33l-.06.06a2 2 0 01-2.83 0 2 2 0 010-2.83l.06-.06A1.65 1.65 0 004.68 15a1.65 1.65 0 00-1.51-1H3a2 2 0 010-4h.09A1.65 1.65 0 004.6 9a1.65 1.65 0 00-.33-1.82l-.06-.06a2 2 0 010-2.83 2 2 0 012.83 0l.06.06A1.65 1.65 0 009 4.68a1.65 1.65 0 001-1.51V3a2 2 0 014 0v.09a1.65 1.65 0 001 1.51 1.65 1.65 0 001.82-.33l.06-.06a2 2 0 012.83 0 2 2 0 010 2.83l-.06.06A1.65 1.65 0 0019.4 9a1.65 1.65 0 001.51 1H21a2 2 0 010 4h-.09a1.65 1.65 0 00-1.51 1z" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'qr':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          {/* top-left finder */}
          <Rect x={3}  y={3}  width={8} height={8} rx={1} stroke={color} strokeWidth={2} />
          <Rect x={5}  y={5}  width={4} height={4} fill={color} />
          {/* top-right finder */}
          <Rect x={13} y={3}  width={8} height={8} rx={1} stroke={color} strokeWidth={2} />
          <Rect x={15} y={5}  width={4} height={4} fill={color} />
          {/* bottom-left finder */}
          <Rect x={3}  y={13} width={8} height={8} rx={1} stroke={color} strokeWidth={2} />
          <Rect x={5}  y={15} width={4} height={4} fill={color} />
          {/* bottom-right data dots */}
          <Rect x={13} y={13} width={3} height={3} fill={color} />
          <Rect x={18} y={13} width={3} height={3} fill={color} />
          <Rect x={13} y={18} width={3} height={3} fill={color} />
          <Rect x={18} y={18} width={3} height={3} fill={color} />
        </Svg>
      );
    case 'log-out':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Path d="M9 21H5a2 2 0 01-2-2V5a2 2 0 012-2h4" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
          <Path d="M16 17l5-5-5-5M21 12H9" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
        </Svg>
      );
    case 'search':
      return (
        <Svg viewBox={vb} {...s} fill="none">
          <Circle cx={11} cy={11} r={8} stroke={color} strokeWidth={2} />
          <Line x1={16.5} y1={16.5} x2={22} y2={22} stroke={color} strokeWidth={2.5} strokeLinecap="round" />
        </Svg>
      );
    default:
      return null;
  }
}
