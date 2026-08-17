module.exports = {
  root: true,
  extends: '@react-native',
  rules: {
    // Project style: aligned object values and compact JSX
    'prettier/prettier': 'off',
    // Console logging is intentional — field debugging with no debugger attached
    'no-console': 'off',
    // TypeScript method overloads look like duplicates to the base rule;
    // tsc enforces the real constraint.
    'no-dupe-class-members': 'off',
  },
};
