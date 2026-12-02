module.exports = function (config) {
  require('./karma.conf')(config);

  config.set({
    reporters: ['progress'],
    // Floor just below measured coverage (statements 96.3, branches 90.4, functions 94.5, lines 97.3); raise as tests grow.
    coverageReporter: {
      ...config.coverageReporter,
      check: {
        global: {
          statements: 95,
          branches: 89,
          functions: 93,
          lines: 96,
        },
      },
    },
    browsers: ['ChromeHeadlessCI'],
    customLaunchers: {
      ChromeHeadlessCI: {
        base: 'ChromeHeadless',
        flags: ['--no-sandbox', '--disable-gpu', '--disable-software-rasterizer'],
      },
    },
    singleRun: true,
    restartOnFileChange: false,
  });
};
