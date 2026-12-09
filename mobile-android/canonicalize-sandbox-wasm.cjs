// Canonical LEB re-encoding only, no optimizer or opcode substitution.
// LLVM 19 pads call_indirect's table 0 as a five-byte LEB; pre-reference-types
// engines (including WebView 91) require the single 0 byte. See Rust's 2024-09-24
// "WebAssembly targets: change in default target-features".
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
(async()=>{
    const output=path.resolve(process.argv[2]),tool=path.resolve(process.argv[3]);
    const wabt=await require(tool)();
    for(const filename of ['v86.wasm','v86-fallback.wasm']){
        const file=path.join(output,filename),before=fs.readFileSync(file);
        const module=wabt.readWasm(before,{readDebugNames:true,reference_types:true,simd:true,bulk_memory:true,multi_value:true});
        module.validate();
        const text=module.toText({foldExprs:false,inlineExport:false});
        assert.ok(!/\b(?:table\.(?:get|set|grow|size|fill)|ref\.(?:null|func))\b/.test(text),'Requires actual reference-type semantics, cannot use legacy encoding only');
        if(filename.includes('fallback'))assert.ok(!/\bv128\b/.test(text),'Fallback must not require SIMD');
        const result=module.toBinary({canonicalize_lebs:true,relocatable:false,write_debug_names:true});
        const after=Buffer.from(result.buffer);
        const a=new WebAssembly.Module(before),b=new WebAssembly.Module(after);
        assert.deepEqual(WebAssembly.Module.imports(a),WebAssembly.Module.imports(b),'imports preserved');
        assert.deepEqual(WebAssembly.Module.exports(a),WebAssembly.Module.exports(b),'exports preserved');
        // A canonical re-encoding is idempotent; this also checks the resulting module.
        const roundTrip=wabt.readWasm(after,{readDebugNames:true,reference_types:true,simd:true,bulk_memory:true,multi_value:true});
        roundTrip.validate();
        assert.ok(after.equals(Buffer.from(roundTrip.toBinary({canonicalize_lebs:true,relocatable:false,write_debug_names:true}).buffer)),'canonical output stable');
        fs.writeFileSync(file,after);module.destroy();roundTrip.destroy();
        console.log('Canonical LEB',filename,before.length,'->',after.length);
    }
})().catch(error=>{console.error(error);process.exitCode=1;});
