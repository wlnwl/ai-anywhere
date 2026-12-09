(function (root) {
    'use strict';
    const LIMIT = 32 * 1024 * 1024;
    class SandboxMachine {
        constructor(V86, options) {
            this.V86 = V86; this.options = options; this.vm = null; this.line = '';
            this.ready = false; this.pending = null; this.closed = false; this.booting = null;
            this.captured = ''; this.capture = false; this.reserved = false;
            this.nonce = Math.random().toString(36).slice(2) + Date.now().toString(36);
        }
        async boot(archive) {
            if (this.vm) throw Error('沙箱已经启动。');
            const assets = this.options.assets;
            const image = name => typeof assets[name] === 'string' ? {url: assets[name]} : {buffer: assets[name]};
            const vm = this.vm = new this.V86({wasm_path: assets.wasm, bios: image('bios'), vga_bios: image('vgabios'),
                bzimage: image('kernel'), memory_size: 192 * 1024 * 1024, vga_memory_size: 1024 * 1024,
                filesystem: {basefs:assets.fs,baseurl:assets.files}, net_device: {type:'none'}, disable_speaker: true, disable_keyboard: true, disable_mouse: true,
                cmdline: 'console=ttyS0 tsc=reliable random.trust_cpu=on', autostart: true});
            const startup = new Promise((resolve,reject) => { this.booting = {resolve,reject}; });
            vm.add_listener('serial0-output-byte', byte => this.serial(byte));
            this.bootTimer = setTimeout(() => {if(this.booting){this.booting.reject(Error('离线系统启动超时。'));this.booting=null;this.close();}},180000);
            await startup;
            if (this.closed) throw Error('沙箱已关闭。');
            if (archive) {
                if (!(archive instanceof Uint8Array) || archive.length > LIMIT + 1024 * 1024) throw Error('保存的工作文件超过限制。');
                await vm.create_file('bridge/restore.tar', archive);
                await this.control('tar xf /bridge/restore.tar -C /work', false);
            }
            this.ready = true;
            return this;
        }
        serial(byte) {
            const ch = String.fromCharCode(byte); this.line += ch;
            if (this.line.length > 131072) this.line = this.line.slice(-65536);
            if(this.booting&&!this.bootstrap&&this.line.endsWith('~% ')){
                this.bootstrap=true;this.line='';
                this.vm.serial0_send('stty -echo; mount --bind /dev /mnt/dev; mount --bind /proc /mnt/proc; chroot /mnt /bin/sh -c \'export PATH=/usr/local/bin:/usr/bin:/bin HOME=/root TERM=dumb PS1="" PS2=""; cd /work; printf "\\nAIA_GUEST_READY\\n"; exec /bin/sh\'\n');
                return;
            }
            if (ch !== '\n') return;
            const bytes=Uint8Array.from(this.line.replace(/\r?\n$/, ''),ch=>ch.charCodeAt(0));
            const line = new TextDecoder().decode(bytes); this.line = '';
            if (line === 'AIA_GUEST_READY' && this.booting) {
                clearTimeout(this.bootTimer);const b=this.booting;this.booting=null;b.resolve();return;
            }
            const marker='\x1eAIA_'+this.nonce+':';
            if (line.startsWith(marker) && this.pending) {
                const parts=line.slice(marker.length).split(':');const p=this.pending;this.pending=null;clearTimeout(p.timer);
                const exit=Number(parts[0]);const saved=parts[1]==='saved';
                p.resolve({exit, saved});return;
            }
            if (this.options.output && (this.ready || this.capture)) this.options.output(line+'\n');
            if (this.capture) this.captured=(this.captured+line+'\n').slice(-64000);
        }
        async run(command) {
            if (!this.ready || this.closed) throw Error('离线系统尚未就绪。');
            if(typeof command !== 'string' || !command.trim() || command.length>16000 || command.includes('\0')) throw Error('请输入不超过 16000 字的命令。');
            if(this.reserved||this.pending)throw Error('上一条命令仍在运行。');
            this.reserved=true;this.captured='';this.capture=true;
            try{
                await this.vm.create_file('bridge/command.sh',new TextEncoder().encode(command+'\n'));
                const result=await this.control('cd /work; timeout -s KILL 120 /bin/sh /bridge/command.sh',true);
                result.output=this.captured;return result;
            }finally{this.capture=false;this.reserved=false;}
        }
        async control(command,snapshot) {
            if(this.pending) throw Error('上一条命令仍在运行。');
            const marker='\\036AIA_'+this.nonce;
            let script=command+'\naia_status=$?\naia_saved=none\n';
            if(snapshot) script+="set -o pipefail\naia_bytes=$(find /work -type f -exec /bin/busybox stat -c %s {} + | awk '{n+=$1} END {printf \"%.0f\", n}')\nif [ \"$aia_bytes\" -le 33554432 ] && [ \"$(find /work | wc -l)\" -le 4096 ]; then\n  if tar cf - -C /work . | head -c 34603009 > /bridge/work.tar; then\n    if [ \"$(/bin/busybox stat -c %s /bridge/work.tar)\" -le 34603008 ]; then aia_saved=saved; fi\n  fi\nfi\n";
            script+='printf "\\n'+marker+':%s:%s\\n" "$aia_status" "$aia_saved"\n';
            await this.vm.create_file('bridge/control.sh',new TextEncoder().encode(script));
            const result=new Promise((resolve,reject)=>{
                const timer=setTimeout(()=>{if(this.pending){this.pending=null;reject(Error('命令没有按时结束，保存仍保留上一次成功的版本。'));this.close();}},150000);
                this.pending={resolve,reject,timer};
            });
            this.vm.serial0_send('/bin/sh /bridge/control.sh\n');
            const response=await result;
            if(snapshot&&response.saved){
                const bytes=await this.vm.read_file('bridge/work.tar');
                if(bytes.length>LIMIT+1024*1024) throw Error('工作文件超出 32 MiB；原保存版本保留。');
                if(this.options.save) await this.options.save(bytes);
            }
            return response;
        }
        async importFile(name,bytes){
            if(!this.ready||this.closed||this.reserved||this.pending)throw Error('请等待沙箱空闲。');
            if(typeof name!=='string'||!name||name.length>120||name==='.'||name==='..'||/[\/\\\x00-\x1f]/.test(name))throw Error('文件名不适用于工作区。');
            if(!(bytes instanceof Uint8Array)||bytes.length>16*1024*1024)throw Error('单次导入最多 16 MiB。');
            this.reserved=true;
            try{await this.vm.create_file('work/'+name,bytes);return await this.control('true',true);}
            finally{this.reserved=false;}
        }
        async close() {
            if(this.closed)return;this.closed=true;this.ready=false;clearTimeout(this.bootTimer);
            if(this.booting){this.booting.reject(Error('启动已停止。'));this.booting=null;}
            if(this.pending){clearTimeout(this.pending.timer);this.pending.reject(Error('已停止；保留上次完成并保存的工作文件。'));this.pending=null;}
            if(this.vm){const vm=this.vm;this.vm=null;await vm.destroy();}
        }
    }
    root.SandboxMachine=SandboxMachine;
    if(typeof module!=='undefined')module.exports={SandboxMachine};
})(typeof globalThis!=='undefined'?globalThis:this);
