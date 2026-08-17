const { getDefaultConfig, mergeConfig } = require('@react-native/metro-config');

const config = {
  resolver: {
    // Support .cjs files required by protobufjs
    sourceExts: ['js', 'jsx', 'ts', 'tsx', 'cjs', 'json'],
  },
};

module.exports = mergeConfig(getDefaultConfig(__dirname), config);
