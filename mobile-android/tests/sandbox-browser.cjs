// Actual headless Chromium/WebView-equivalent assets + IndexedDB + WASM guest.
// Uses an isolated temporary browser profile and only synthetic test files.
const fs=require('node:fs'),path=require('node:path'),https=require('node:https'),cp=require('node:child_process'),assert=require('node:assert/strict'),WebSocket=require('ws');
const root=path.resolve(__dirname,'../assets/sandbox'),out=path.resolve(__dirname,'../out/sandbox-browser-tests');
fs.mkdirSync(out,{recursive:true});const profile=fs.mkdtempSync(path.join(out,'profile-'));
const certPath=path.join(out,'fixture-cert.pem'),keyPath=path.join(out,'fixture-key.pem');
if(!fs.existsSync(certPath)||!fs.existsSync(keyPath)){
    const script=[
        'import sys,datetime,ipaddress',
        'from pathlib import Path',
        'from cryptography import x509',
        'from cryptography.x509.oid import NameOID',
        'from cryptography.hazmat.primitives import hashes,serialization',
        'from cryptography.hazmat.primitives.asymmetric import rsa',
        'key=rsa.generate_private_key(public_exponent=65537,key_size=2048)',
        'name=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,"AI Anywhere isolated sandbox fixture")])',
        'now=datetime.datetime.now(datetime.timezone.utc)',
        'cert=x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key()).serial_number(x509.random_serial_number()).not_valid_before(now-datetime.timedelta(minutes=1)).not_valid_after(now+datetime.timedelta(days=2)).add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address("127.0.0.1"))]),critical=False).sign(key,hashes.SHA256())',
        'Path(sys.argv[1]).write_bytes(cert.public_bytes(serialization.Encoding.PEM))',
        'Path(sys.argv[2]).write_bytes(key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))'
    ].join('\n');
    const built=cp.spawnSync('python',['-c',script,certPath,keyPath],{windowsHide:true,encoding:'utf8'});if(built.status!==0)throw Error(built.stderr);
}
const binary=process.env.SANDBOX_TEST_BROWSER||'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
let browser,ws,checks=0,requestId=0,pageErrors=0,rejectedMain=false,fallbackLoads=0;const pending=new Map();const servers=[];
const wait=ms=>new Promise(r=>setTimeout(r,ms));
const check=(yes,label)=>{assert.ok(yes,label);checks++;console.log('PASS',label);};
function staticServer(){const server=https.createServer({key:fs.readFileSync(keyPath),cert:fs.readFileSync(certPath)},(req,res)=>{const name=decodeURIComponent(req.url.split('?')[0]).replace(/^\//,'')||'index.html';
    if(!/^[a-zA-Z0-9._/-]+$/.test(name)||name.includes('..')){res.writeHead(403);return res.end();}
    if(process.argv.includes('--fallback')&&name==='v86.wasm'&&!rejectedMain){rejectedMain=true;res.writeHead(200,{'Content-Type':'application/wasm'});return res.end(Buffer.from([0,0,0,0]));}
    if(name==='v86-fallback.wasm')fallbackLoads++;
    const file=path.join(root,name);if(!fs.existsSync(file)||!fs.statSync(file).isFile()){res.writeHead(404);return res.end();}
    const ext=path.extname(name);res.setHeader('Content-Type',({'.js':'text/javascript','.wasm':'application/wasm','.html':'text/html','.json':'application/json','.css':'text/css'})[ext]||'application/octet-stream');fs.createReadStream(file).pipe(res);});
    servers.push(server);return new Promise(resolve=>server.listen(0,'127.0.0.1',()=>resolve('https://127.0.0.1:'+server.address().port+'/')));}
function cdp(method,params={}){const id=++requestId;return new Promise((resolve,reject)=>{pending.set(id,{resolve,reject});ws.send(JSON.stringify({id,method,params}));});}
async function value(expression){const r=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;}
async function until(expression,timeout=180000){const end=Date.now()+timeout;while(Date.now()<end){try{const v=await value(expression);if(v)return v;}catch{}await wait(200);}throw Error('Timed out: '+expression+' status='+await value('document.getElementById("status")?.textContent'));}
const watchdog=setTimeout(()=>{console.error('BROWSER_TEST_TIMEOUT');if(browser)browser.kill();process.exit(2);},360000);
(async()=>{
    const first=await staticServer(),second=await staticServer();
    browser=cp.spawn(binary,['--headless=new','--disable-gpu','--ignore-certificate-errors','--no-proxy-server','--no-first-run','--no-default-browser-check','--disable-background-networking','--disable-sync','--disable-features=msImplicitSignin,msSingleSignOnOSForPrimaryAccountIsShared','--remote-debugging-port=0','--user-data-dir='+profile,first+'#cmd='+encodeURIComponent("printf 'draft-not-run' > should-not-exist")],{windowsHide:true,stdio:'ignore'});
    const active=path.join(profile,'DevToolsActivePort');for(let n=0;!fs.existsSync(active)&&n<100;n++)await wait(100);
    const port=fs.readFileSync(active,'utf8').split('\n')[0];let pages=await(await fetch('http://127.0.0.1:'+port+'/json/list')).json();const target=pages.find(p=>p.type==='page'&&p.url.startsWith(first));
    ws=new WebSocket(target.webSocketDebuggerUrl);await new Promise((r,j)=>{ws.once('open',r);ws.once('error',j);});
    ws.on('message',data=>{const m=JSON.parse(data);if(m.method==='Runtime.exceptionThrown'){pageErrors++;console.error('PAGE_ERROR',JSON.stringify(m.params));}if(pending.has(m.id)){const p=pending.get(m.id);pending.delete(m.id);m.error?p.reject(Error(JSON.stringify(m.error))):p.resolve(m.result);}});
    await cdp('Runtime.enable');await cdp('Page.enable');await cdp('Page.bringToFront');
    await cdp('Emulation.setDeviceMetricsOverride',{width:393,height:852,deviceScaleFactor:1,mobile:true});
    await until('window.aiaGuest?.status().ready');
    check((await value('window.aiaGuest.status()')).busy===false,'real browser guest ready');
    check((await value('document.getElementById("command").value')).includes('draft-not-run'),'URL command only fills draft');
    check((await value('window.aiaGuest.run('+JSON.stringify("test ! -e /work/should-not-exist; echo BROWSER_SHELL_OK")+')')).accepted,'explicit run accepted');
    let r=await until('window.aiaGuest.result().done && window.aiaGuest.result()');check(r.exitCode===0&&r.output.includes('BROWSER_SHELL_OK'),'fragment never auto-executed and shell ran');
    await value('window.aiaGuest.run('+JSON.stringify("python3 -c 'print(6*7)'; node -e 'console.log(4*11)'; printf browser-persist > browser.txt; echo 中文测试")+')');
    r=await until('window.aiaGuest.result().done && window.aiaGuest.result()');check(r.exitCode===0&&r.output.includes('42')&&r.output.includes('44'),'Python and Node execute in browser');
    check(r.output.includes('中文测试'),'UTF-8 guest output preserved');
    check(!r.output.includes('BROWSER_SHELL_OK'),'result contains only this command output');
    await value('(()=>{const input=document.getElementById("import");const dt=new DataTransfer();dt.items.add(new File(["synthetic-import-73"],"selected.txt",{type:"text/plain"}));input.files=dt.files;input.onchange({target:input});})()');
    await until('!window.aiaGuest.status().busy && document.getElementById("status").textContent.includes("已导入并保存")');
    await value('window.aiaGuest.run("cat selected.txt")');r=await until('window.aiaGuest.result().done && window.aiaGuest.result()');
    check(r.output.includes('synthetic-import-73'),'one selected browser File imported into guest and saved');
    const info=await value('window.aiaGuest.exportInfo()');check(info.name==='workspace.tar'&&info.size>0,'export freezes saved workspace');
    const b64=await value('window.aiaGuest.exportChunk(0,Math.min(32768,window.aiaGuest.exportInfo().size))');check(Buffer.from(b64,'base64').includes(Buffer.from('browser-persist')),'export bytes contain actual saved file');
    check(Buffer.from(b64,'base64').includes(Buffer.from('synthetic-import-73')),'export preserves the explicitly imported bytes');
    await cdp('Page.reload');await until('window.aiaGuest?.status().ready');
    await value('window.aiaGuest.run("cat browser.txt")');r=await until('window.aiaGuest.result().done && window.aiaGuest.result()');
    check(r.output.includes('browser-persist'),'IndexedDB restores file after whole page reload');
    await value('document.getElementById("command").value="sleep 30"; document.getElementById("run").click()');
    check((await value('window.aiaGuest.run("echo forbidden")')).accepted===false,'concurrent Agent run rejected');
    await value('document.getElementById("stop").click()');await until('window.aiaGuest.status().ready===false');
    check((await value('window.aiaGuest.result()')).exitCode===null,'stop yields unknown/non-success without replay');
    await cdp('Page.navigate',{url:second});await until('window.aiaGuest?.status().ready');
    await value('window.aiaGuest.run("test ! -e browser.txt")');r=await until('window.aiaGuest.result().done && window.aiaGuest.result()');
    check(r.exitCode===0,'second origin cannot see first conversation files');
    check(pageErrors===0,'no uncaught browser exceptions including cancellation of late filesystem reads');
    if(process.argv.includes('--fallback'))check(fallbackLoads>0,'upstream fallback WASM actually loaded and executed all runtimes');
    const shot=await cdp('Page.captureScreenshot',{format:'png'});fs.writeFileSync(path.join(out,'sandbox.png'),Buffer.from(shot.data,'base64'));
    console.log('SandboxBrowserTest:',checks,'checks passed; real browser WASM/IndexedDB/export/isolation.');
})().catch(error=>{console.error(error);process.exitCode=1;}).finally(async()=>{
    clearTimeout(watchdog);
    if(ws&&ws.readyState===WebSocket.OPEN){
        try{await Promise.race([cdp('Browser.close'),wait(3000)]);}catch{}
        ws.terminate();
    }
    if(browser){browser.kill();browser.unref();}
    for(const server of servers){server.closeAllConnections();server.close();}
    // Chromium can leave its process handle open on Windows after Browser.close.
    // All assertions and exclusively-owned fixture cleanup above have completed.
    process.exit(process.exitCode||0);
});
