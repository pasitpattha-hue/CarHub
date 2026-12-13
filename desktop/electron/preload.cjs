const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('CarHubDesktop', {
  isElectron: true,
  platform: process.platform,
  signInWithGoogle: (params) => ipcRenderer.invoke('carhub:google-oauth', params),
});
