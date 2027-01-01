{
  noTrailingNewline: 'first\nsecond',
  trailingNewline: |||
    first
    second
  |||,
  twoTrailingNewlines: |||
    first
    second
    
  |||,
  leadingNewline: |||
    
    first
    second
  |||,
  blankLine: |||
    first
    
    second
  |||,
  indentedFirstLine: '  first\nsecond\n',
  carriageReturns: 'first\r\nsecond\r\n',
  keys: {
    'first\nsecond': 1,
    |||
      first
      second
    |||: 2,
  },
}
