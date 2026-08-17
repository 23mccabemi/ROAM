const fs = require('fs');
const path = require('path');

const file = path.join(
  __dirname,
  '../node_modules/react-native-svg/common/cpp/react/renderer/components/rnsvg/RNSVGLayoutableShadowNode.cpp'
);

if (!fs.existsSync(file)) process.exit(0);

const src = fs.readFileSync(file, 'utf8');
if (!src.includes('StyleSizeLength')) process.exit(0); // already patched

const fixed = src.replace(/yoga::StyleSizeLength/g, 'yoga::StyleLength');
fs.writeFileSync(file, fixed, 'utf8');
console.log('postinstall: patched react-native-svg StyleSizeLength → StyleLength');
