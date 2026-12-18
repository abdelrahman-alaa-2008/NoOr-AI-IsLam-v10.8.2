// 10.8.7: ينسخ مكتبة التعرّف وملفات WASM داخل التطبيق لتعمل بلا إنترنت
const fs=require('fs'),src='node_modules/@huggingface/transformers/dist',dst='www/vendor/transformers';
fs.mkdirSync(dst,{recursive:true});
const files=fs.readdirSync(src).filter(f=>f==='transformers.min.js'||/^ort.*\.(wasm|mjs)$/.test(f));
if(!files.some(f=>f.endsWith('.wasm')))throw new Error('wasm missing');
files.forEach(f=>fs.copyFileSync(src+'/'+f,dst+'/'+f));console.log(files);
