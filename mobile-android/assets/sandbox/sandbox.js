'use strict';
(function(){
    const $=id=>document.getElementById(id);let machine=null,db=null,busy=false,epoch=0,record=null,exportSnapshot=null,picking=false;
    let lastResult={done:true,output:'',exitCode:null};
    const output=text=>{const el=$('output');el.textContent=(el.textContent+text).slice(-100000);el.scrollTop=el.scrollHeight;};
    const status=text=>$('status').textContent=text;
    function controls(){const ready=machine&&machine.ready&&!machine.closed;$('run').disabled=busy||!ready;$('restart').disabled=busy||!!ready;$('stop').disabled=!machine||machine.closed;$('import').disabled=busy||!ready;}
    function openDatabase(){return new Promise((resolve,reject)=>{const request=indexedDB.open('aia-offline-work',1);request.onupgradeneeded=()=>request.result.createObjectStore('state');request.onerror=()=>reject(Error('本对话的本地存储不可用。'));request.onsuccess=()=>resolve(request.result);});}
    function load(){return new Promise((resolve,reject)=>{const tx=db.transaction('state','readonly');const r=tx.objectStore('state').get('work');r.onsuccess=()=>resolve(r.result||null);r.onerror=()=>reject(Error('无法读取保存的工作文件。'));});}
    function save(bytes){return new Promise((resolve,reject)=>{const value={version:1,bytes:bytes.slice(),savedAt:Date.now()};const tx=db.transaction('state','readwrite');tx.objectStore('state').put(value,'work');tx.oncomplete=()=>{record=value;$('saved').textContent='已保存 '+new Date(value.savedAt).toLocaleString()+' · '+bytes.length+' 字节';resolve();};tx.onerror=()=>reject(Error('本地存储写入失败；原保存版本保留，请勿关闭当前页面。'));tx.onabort=tx.onerror;});}
    function fragment(){const value=new URLSearchParams(location.hash.slice(1)).get('cmd');if(value!==null&&value.length<=16000&&!value.includes('\0'))$('command').value=value;}
    async function boot(){const owner=++epoch;busy=true;controls();status('正在启动离线系统，首次可能需要约一分钟…');
        try{if(!db)db=await openDatabase();record=await load();if(owner!==epoch)return;
            if(record&&(record.version!==1||!(record.bytes instanceof Uint8Array)))throw Error('保存格式无法识别，未覆盖原记录。');
            $('saved').textContent=record?'保存于 '+new Date(record.savedAt).toLocaleString()+'，正在恢复 /work。':'当前对话暂无保存的工作文件。';
            machine=new SandboxMachine(V86,{assets:{wasm:'v86.wasm',bios:'firmware.bin',vgabios:'display-rom.bin',kernel:'kernel.bin',fs:'fs.json',files:'fs/'},output,save});
            await machine.boot(record&&record.bytes);if(owner!==epoch)return;status('已就绪 · 离线 · /work');if(record)$('saved').textContent='已恢复 '+new Date(record.savedAt).toLocaleString()+' 保存的工作文件。';
        }catch(error){if(owner===epoch)status(error.message||'启动失败。');}
        finally{if(owner===epoch){busy=false;controls();}}
    }
    async function execute(command){if(busy||!machine||!machine.ready||machine.closed)throw Error('沙箱尚未就绪或正在运行。');
        const owner=epoch;busy=true;lastResult={done:false,output:'',exitCode:null};controls();status('正在执行…');output('$ '+command+'\n');
        try{const result=await machine.run(command);if(owner!==epoch)return;lastResult={done:true,output:result.output,exitCode:result.exit};
            status('退出码 '+result.exit+(result.saved?' · 工作文件已保存':' · 未保存：请检查容量、文件数或磁盘错误。'));}
        catch(error){if(owner===epoch){lastResult={done:true,output:machine?machine.captured:'',exitCode:null,error:error.message||'执行失败。'};status(lastResult.error);}}
        finally{if(owner===epoch){busy=false;controls();}}
    }
    $('run').onclick=()=>execute($('command').value).catch(error=>status(error.message));
    async function stop(){++epoch;busy=false;picking=false;if(machine)await machine.close();lastResult={done:true,output:machine?machine.captured:'',exitCode:null,error:'已停止，未自动重试。'};status('已停止，保留上次完成并保存的工作文件。');controls();}
    $('stop').onclick=stop;$('restart').onclick=boot;
    document.querySelectorAll('[data-command]').forEach(button=>button.onclick=()=>{$('command').value=button.dataset.command;});
    async function pickerReturn(){
        if(document.hidden)await new Promise(resolve=>{const changed=()=>{if(!document.hidden){document.removeEventListener('visibilitychange',changed);resolve();}};document.addEventListener('visibilitychange',changed);});
        if(!picking)return false;picking=false;
        if(machine&&!machine.closed&&machine.vm)await machine.vm.run();return true;
    }
    $('import').onclick=()=>{picking=true;busy=true;};
    $('import').addEventListener('cancel',async()=>{await pickerReturn();busy=false;controls();status('已取消导入。');});
    $('import').onchange=async event=>{const file=event.target.files&&event.target.files[0];event.target.value='';
        const wasPicker=picking;if(wasPicker)await pickerReturn();
        if(!file||(!wasPicker&&busy)||!machine||machine.closed){if(wasPicker){busy=false;controls();}return;}
        const owner=epoch;busy=true;controls();status('正在导入所选文件…');
        try{if(file.size>16*1024*1024)throw Error('单次导入最多 16 MiB。');const bytes=new Uint8Array(await file.arrayBuffer());if(owner!==epoch)return;
            const result=await machine.importFile(file.name,bytes);if(owner===epoch)status(result.saved?'已导入并保存：'+file.name:'已导入，但工作区超出保存限制。');}
        catch(error){if(owner===epoch)status(error.message||'导入失败。');}finally{if(owner===epoch){busy=false;controls();}}
    };
    // Only guest code/output and this origin's saved archive; no Android bridge.
    window.aiaGuest=Object.freeze({
        status:()=>({ready:!!(machine&&machine.ready&&!machine.closed),busy}),
        run:code=>{if(typeof code!=='string'||!code.trim()||code.length>16000||code.includes('\0'))return {accepted:false,error:'命令为空或超过限制。'};
            if(busy||!machine||!machine.ready||machine.closed)return {accepted:false,error:'沙箱尚未就绪或正在运行。'};
            execute(code);return {accepted:true};},
        result:()=>Object.assign({},lastResult),
        exportInfo:()=>{exportSnapshot=record&&record.bytes?record.bytes.slice():null;return {size:exportSnapshot?exportSnapshot.length:0,name:'workspace.tar'};},
        exportChunk:(offset,length)=>{if(!exportSnapshot||!Number.isInteger(offset)||!Number.isInteger(length)||offset<0||length<0||length>32768||offset+length>exportSnapshot.length)throw Error('导出范围无效。');
            let text='';for(const b of exportSnapshot.subarray(offset,offset+length))text+=String.fromCharCode(b);return btoa(text);}
    });
    window.addEventListener('hashchange',fragment);window.addEventListener('pagehide',stop);
    document.addEventListener('visibilitychange',()=>{
        if(document.hidden){if(picking&&machine&&machine.vm)machine.vm.stop();else stop();}
    });
    fragment();boot();
})();
