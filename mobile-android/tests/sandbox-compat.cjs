// Binary evidence for the WebView 91 regression; no device or altered browser flags.
const fs=require('node:fs'),path=require('node:path'),zlib=require('node:zlib'),crypto=require('node:crypto'),assert=require('node:assert/strict'),cp=require('node:child_process');
const base=path.resolve(__dirname,'..'),cache=path.join(base,'out/sandbox-prep');
function tarEntry(tar,wanted){for(let at=0;at+512<=tar.length;){const header=tar.subarray(at,at+512);const name=header.subarray(0,100).toString().split('\0')[0];if(!name)break;const size=parseInt(header.subarray(124,136).toString().replace(/\0/g,'').trim(),8)||0;at+=512;if(name===wanted)return tar.subarray(at,at+size);at+=Math.ceil(size/512)*512;}throw Error('Missing pinned archive entry '+wanted);}
function indirectEncodings(file,bytes){return new Promise((resolve,reject)=>{
    const child=cp.spawn(process.execPath,[path.join(cache,'wabt/wasm-objdump.cjs'),'-d',file],{windowsHide:true,stdio:['ignore','pipe','pipe']});
    let tail='',error='';const lengths=[];
    child.stdout.on('data',chunk=>{const lines=(tail+chunk.toString()).split('\n');tail=lines.pop();
        for(const line of lines){const match=/^\s*([0-9a-f]+):.*\|\s*call_indirect\s/.exec(line);if(!match)continue;
            let at=parseInt(match[1],16);assert.equal(bytes[at++],0x11);while(bytes[at++]&0x80){}
            const start=at;let value=0,shift=0;do{const byte=bytes[at++];value|=(byte&127)<<shift;shift+=7;if(!(byte&128))break;}while(shift<35);
            assert.equal(value,0);lengths.push(at-start);
        }});
    child.stderr.on('data',chunk=>error=(error+chunk.toString()).slice(-2000));child.on('error',reject);
    child.on('exit',code=>code===0?resolve(lengths):reject(Error(error||'objdump failed')));
});}
(async()=>{
    const lock=JSON.parse(fs.readFileSync(path.join(base,'sandbox-sources.json'),'utf8'));const item=lock.artifacts.find(x=>x.name==='v86.tgz');
    const tgz=fs.readFileSync(path.join(cache,'v86.tgz'));assert.equal(crypto.createHash('sha256').update(tgz).digest('hex'),item.sha256);
    const original=tarEntry(zlib.gunzipSync(tgz),'package/build/v86-fallback.wasm');
    const canonical=fs.readFileSync(path.join(base,'assets/sandbox/v86-fallback.wasm'));
    const wabt=await require(path.join(cache,'wabt/index.js'))();
    const legacy={readDebugNames:true,reference_types:false,simd:false,bulk_memory:true,multi_value:true};
    const originalFile=path.join(cache,'original-fallback.wasm');fs.writeFileSync(originalFile,original);
    const oldLengths=await indirectEncodings(originalFile,original),newLengths=await indirectEncodings(path.join(base,'assets/sandbox/v86-fallback.wasm'),canonical);
    assert.equal(oldLengths.length,64,'all actual fallback call_indirect instructions identified by WABT');
    assert.ok(oldLengths.every(n=>n===5),'original table-zero operand uses padded five-byte LEB');
    assert.equal(newLengths.length,oldLengths.length,'same indirect-call count');
    assert.ok(newLengths.every(n=>n===1),'canonical table-zero operand is the legacy single byte');
    const next=wabt.readWasm(canonical,legacy);next.validate();next.destroy();
    assert.ok(canonical.length<original.length,'canonical file has shorter equivalent encoding');
    const a=new WebAssembly.Module(original),b=new WebAssembly.Module(canonical);
    assert.deepEqual(WebAssembly.Module.imports(a),WebAssembly.Module.imports(b));
    assert.deepEqual(WebAssembly.Module.exports(a),WebAssembly.Module.exports(b));
    console.log('SandboxCompatTest: 9 checks passed. All 64 real call_indirect table-zero operands change from 5 bytes to the legacy 1 byte; interfaces preserved.');
})().catch(error=>{console.error(error);process.exitCode=1;});
