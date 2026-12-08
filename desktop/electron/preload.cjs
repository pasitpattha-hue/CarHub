const { contextBridge } = require('electron');

contextBridge.exposeInMainWorld('CarHubDesktop', {
  isElectron: true,
  platform: process.platform,
});
