// Real v86 execution. No phone, host-shell bridge, external network or real user files.
const fs=require('node:fs'),path=require('node:path'),http=require('node:http'),assert=require('node:assert/strict'),vm=require('node:vm');
const root=path.resolve(__dirname,'../assets/sandbox');
const {V86}=require(path.resolve(__dirname,'../out/sandbox-prep/package/build/libv86.mjs'));
vm.runInThisContext(fs.readFileSync(path.join(root,'machine.js'),'utf8'),{filename:'machine.js'});
const buffer=name=>{const data=fs.readFileSync(path.join(root,name));return data.buffer.slice(data.byteOffset,data.byteOffset+data.byteLength);};
const server=http.createServer((req,res)=>{const name=decodeURIComponent(req.url.split('?')[0]).replace(/^\//,'');if(!/^(fs\.json|fs\/[0-9a-f]{64}\.bin)$/.test(name)){res.writeHead(404);return res.end();}
    const file=path.join(root,name);res.writeHead(200,{'Content-Type':name.endsWith('.json')?'application/json':'application/octet-stream'});fs.createReadStream(file).pipe(res);});
let machine,archive,output='',checks=0;
const check=(condition,label)=>{assert.ok(condition,label);checks++;console.log('PASS',label);};
const watchdog=setTimeout(()=>{console.error('SANDBOX_TEST_TIMEOUT');process.exit(2);},300000);
(async()=>{
    await new Promise(r=>server.listen(0,'127.0.0.1',r));const base='http://127.0.0.1:'+server.address().port+'/';
    const assets={wasm:path.join(root,'v86.wasm'),bios:buffer('firmware.bin'),vgabios:buffer('display-rom.bin'),kernel:buffer('kernel.bin'),fs:path.join(root,'fs.json'),files:path.join(root,'fs')+path.sep};
    function create(){return new SandboxMachine(V86,{assets,output:text=>{output+=text;process.stdout.write(text);},save:async bytes=>{archive=bytes.slice();}});}
    const started=Date.now();machine=create();await machine.boot();console.log('BOOT_MS',Date.now()-started);check(machine.ready,'actual Linux guest booted');
    let result=await machine.run("python3 -c 'import sys;print(\"PYTHON_VERSION=\"+sys.version.split()[0]);print(\"PY_SUM=\"+str(sum(range(100))))'\nnode -e 'console.log(\"NODE_VERSION=\"+process.version);console.log(\"NODE_SUM=\"+(6*7))'\nprintf 'persisted-42\\n' > sample.txt\ncat sample.txt\nuname -r\ncat /proc/net/dev");
    check(result.exit===0,'shell exited successfully');check(output.includes('PYTHON_VERSION=3.12.'),'real Python runtime');
    check(output.includes('PY_SUM=4950'),'Python executed computation');check(output.includes('NODE_VERSION=v22.'),'real Node runtime');
    check(output.includes('NODE_SUM=42'),'Node executed computation');check(output.includes('persisted-42'),'shell created and read file');
    check(output.includes('6.8.12'),'actual kernel version');check(!/\beth0:/.test(output),'no network interface');
    check(archive&&archive.length>0,'workspace tar actually captured');const saved=archive.slice();
    await machine.close();output='';machine=create();await machine.boot(saved);result=await machine.run('cat sample.txt');
    check(output.includes('persisted-42')&&result.exit===0,'files survive full guest destruction and fresh boot');
    await machine.close();output='';machine=create();await machine.boot();result=await machine.run('test ! -e sample.txt');
    check(result.exit===0,'independent workspace does not inherit previous files');
    const previousArchive=archive.slice();result=await machine.run("python3 -c 'f=open(\"sparse.bin\",\"wb\");f.seek(40*1024*1024);f.write(b\"x\");f.close()'");
    check(result.exit===0&&!result.saved,'oversize sparse file is not miscounted as a small allocated file');
    check(Buffer.from(archive).equals(Buffer.from(previousArchive)),'failed size validation preserves previous committed archive');
    const pending=machine.run('sleep 30');const cancelled=assert.rejects(pending);await new Promise(r=>setTimeout(r,100));await machine.close();await cancelled;checks++;
    check(machine.closed,'cancellation destroys guest');
    console.log('SandboxRuntimeTest:',checks,'checks passed; real Linux/Python/Node/sh and archive restore.');
})().catch(error=>{console.error(error);process.exitCode=1;}).finally(async()=>{clearTimeout(watchdog);if(machine)await machine.close();server.close();});
