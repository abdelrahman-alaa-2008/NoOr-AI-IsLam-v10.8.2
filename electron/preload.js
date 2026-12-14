// جسر آمن بين صفحة التطبيق ونظام التشغيل (تشغيل مع بدء النظام وغيره)
const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('NoorDesktop', {
  isDesktop: true,
  platform: process.platform,
  getAutoStart: () => ipcRenderer.invoke('noor:getAutoStart'),
  setAutoStart: (on) => ipcRenderer.invoke('noor:setAutoStart', !!on),
  setSalawatSound: (buf) => ipcRenderer.invoke('noor:setSalawatSound', buf)
});
