const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('CarHubDesktop', {
  isElectron: true,
  platform: process.platform,
  signInWithGoogle: (params) => ipcRenderer.invoke('carhub:google-oauth', params),
  refreshGoogleToken: (params) => ipcRenderer.invoke('carhub:google-oauth-refresh', params),
  getGoogleAuthStatus: () => ipcRenderer.invoke('carhub:google-oauth-status'),
  saveGoogleClientSecret: (secret) => ipcRenderer.invoke('carhub:google-oauth-save-secret', secret),
  clearGoogleTokens: () => ipcRenderer.invoke('carhub:google-oauth-clear'),
  getOAuthRedirectUri: () => ipcRenderer.invoke('carhub:google-oauth-redirect-uri'),
  launchPersonalOsApp: (appId) => ipcRenderer.invoke('personalos:launch-app', appId),
  getPersonalOsAppsStatus: () => ipcRenderer.invoke('personalos:apps-status'),
});
