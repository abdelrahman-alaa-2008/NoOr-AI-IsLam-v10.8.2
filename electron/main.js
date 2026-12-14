const { app, BrowserWindow, session, Menu, shell, Tray, ipcMain, powerSaveBlocker } = require('electron');
const path = require('path');
app.setAppUserModelId('com.noor.islam');
let win, tray, quitting = false;
const startHidden = process.argv.includes('--hidden') || (process.platform === 'darwin' && app.getLoginItemSettings().wasOpenedAtLogin);
// نسخة واحدة فقط: لا نفتح نافذة ثانية
if (!app.requestSingleInstanceLock()) { app.quit(); } else { app.on('second-instance', () => { if (win) { win.show(); win.focus(); } }); }
function createWindow() {
  win = new BrowserWindow({
    width: 1200, height: 800, title: 'نور الإسلام', show: !startHidden,
    icon: path.join(__dirname, '..', 'build', 'icon.png'),
    webPreferences: { contextIsolation: true, preload: path.join(__dirname, 'preload.js'), autoplayPolicy: 'no-user-gesture-required', backgroundThrottling: false }
  });
  Menu.setApplicationMenu(null);
  win.on('close', (e) => { if (!quitting) { e.preventDefault(); win.hide(); } }); // يبقى التطبيق شغالاً للأذان
  win.loadFile(path.join(__dirname, '..', 'www', 'index.html'));
  win.webContents.setWindowOpenHandler(({ url }) => { shell.openExternal(url); return { action: 'deny' }; });
}
app.whenReady().then(() => {
  // allow mic, camera, location, notifications, media, fullscreen, etc.
  session.defaultSession.setPermissionRequestHandler((wc, perm, cb) => cb(true));
  session.defaultSession.setPermissionCheckHandler(() => true);
  // السماح بتحميل الصوت من خوادم أخرى (للتحميل بدون إنترنت)
  session.defaultSession.webRequest.onHeadersReceived((d, cb) => {
    const h = d.responseHeaders || {};
    h['Access-Control-Allow-Origin'] = ['*'];
    cb({ responseHeaders: h });
  });
  createWindow();
  try {
    tray = new Tray(path.join(__dirname, '..', 'build', 'icon.png'));
    tray.setToolTip('نور الإسلام');
    tray.setContextMenu(Menu.buildFromTemplate([
      { label: 'فتح', click: () => { win.show(); win.focus(); } },
      { label: 'خروج', click: () => { quitting = true; app.quit(); } }
    ]));
    tray.on('click', () => { win.show(); win.focus(); });
  } catch (e) {}
  // لا يدخل النظام في سبات التطبيق: يبقى الأذان والتذكير يعملان
  try { powerSaveBlocker.start('prevent-app-suspension'); } catch (e) {}
  const loginArgs = { openAtLogin: true, openAsHidden: true, args: ['--hidden'] };
  if (app.getLoginItemSettings().openAtLogin === false && !require('fs').existsSync(path.join(app.getPath('userData'), '.autostart-off'))) app.setLoginItemSettings(loginArgs);
  ipcMain.handle('noor:getAutoStart', () => app.getLoginItemSettings().openAtLogin);
  ipcMain.handle('noor:setAutoStart', (e, on) => {
    const flag = path.join(app.getPath('userData'), '.autostart-off');
    try { if (on) require('fs').rmSync(flag, { force: true }); else require('fs').writeFileSync(flag, '1'); } catch (err) {}
    app.setLoginItemSettings(on ? loginArgs : { openAtLogin: false });
    return app.getLoginItemSettings().openAtLogin;
  });
  // نغمة تذكير الصلاة على النبي التي يرفعها المستخدم: نكتبها مكان النغمة الافتراضية ليستعملها مُجدول النظام والتطبيق مقفول
  ipcMain.handle('noor:setSalawatSound', (e, buf) => {
    try {
      const fs = require('fs'), f = path.join(app.getPath('userData'), 'sounds', 'salawat.mp3');
      if (buf && buf.byteLength) { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, Buffer.from(buf)); }
      else fs.rmSync(f, { force: true });   // يعود للنغمة الافتراضية (تُستخرج تلقائياً عند أول استخدام)
      return true;
    } catch (err) { return false; }
  });
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});
app.on('before-quit', () => { quitting = true; });
