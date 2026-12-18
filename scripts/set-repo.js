// تغيير اسم المستودع في كل الملفات بأمر واحد:  node scripts/set-repo.js NoOr-AI-IsLam-v10.8.7
const fs=require('fs'),name=process.argv[2];
if(!/^[\w.-]+$/.test(name||'')){console.error('usage: node scripts/set-repo.js <repo-name>');process.exit(1)}
const re=/(abdelrahman-alaa-2008(?:\/|\.github\.io\/))NoOr-AI-IsLam[\w.-]*?(?=\.git\b|[\/"'`\s)]|$)/g;
for(const f of ['index.html','www/index.html','version.json','www/version.json','README.md']){
  const s=fs.readFileSync(f,'utf8'),n=s.replace(re,(m,p)=>p+name);
  if(n!==s){fs.writeFileSync(f,n);console.log('updated',f)}
}
