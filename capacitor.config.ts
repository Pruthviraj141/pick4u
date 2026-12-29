import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.pruthviraj.callassistant',
  appName: 'Call Assistant',
  webDir: 'dist',
  plugins: {
    SystemBars: {
      style: 'DARK',
      initialViewportFitValueHint: 'cover',
    },
  }
};

export default config;
