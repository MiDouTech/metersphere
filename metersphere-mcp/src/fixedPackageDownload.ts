import {createHash} from 'node:crypto';
type Client={callNativeTool(name:string,args:Record<string,unknown>):Promise<unknown>};
function result(raw:unknown):Record<string,unknown>{if(!raw||typeof raw!=='object')throw Error('PACKAGE_RESPONSE_INVALID');const r=raw as Record<string,unknown>;if(r.isError||r.error)throw Error('PACKAGE_REQUEST_FAILED');if(r.structuredContent)return result(r.structuredContent);if(r.result)return result(r.result);if(Array.isArray(r.content)){const c=r.content.find((v:{type?:string})=>v.type==='text');if(c?.text)return result(JSON.parse(c.text));}return r;}
/** Download only. Entrypoint loading remains an explicitly authorized host responsibility. */
export async function downloadFixedPackage(client:Client,args:{projectId:string;versionId:string;expectedHash:string;validationCandidate?:boolean}):Promise<{bytes:Buffer;manifest:Record<string,unknown>}> {
  if(!/^[a-f0-9]{64}$/.test(args.expectedHash))throw Error('PACKAGE_HASH_INVALID');
  const version=result(await client.callNativeTool('metersphere.execution_package.get',{projectId:args.projectId,versionId:args.versionId}));
  if(version.versionId!==args.versionId||version.bundleHash!==args.expectedHash||!(version.status==='PUBLISHED'||args.validationCandidate&&version.status==='CANDIDATE'))throw Error('PACKAGE_VERSION_MISMATCH');
  const parts:Buffer[]=[];let offset=0,total:unknown;
  for(let i=0;i<161;i++){
    const chunk=result(await client.callNativeTool('metersphere.execution_package.download',{projectId:args.projectId,versionId:args.versionId,expectedHash:args.expectedHash,offset}));
    if(chunk.sha256!==args.expectedHash||typeof chunk.base64!=='string'||!/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(chunk.base64))throw Error('PACKAGE_CHUNK_INVALID');
    const bytes=Buffer.from(chunk.base64,'base64');if(bytes.length>65536)throw Error('PACKAGE_CHUNK_TOO_LARGE');
    if(typeof chunk.size!=='number'||!Number.isInteger(chunk.size)||chunk.size<1||chunk.size>10485760||total!==undefined&&total!==chunk.size)throw Error('PACKAGE_SIZE_INVALID');total=chunk.size;
    if(chunk.nextOffset!==offset+bytes.length||chunk.nextOffset>chunk.size||bytes.length===0&&!chunk.eof)throw Error('PACKAGE_OFFSET_INVALID');
    offset=chunk.nextOffset as number;parts.push(bytes);
    if(chunk.eof===true){if(offset!==total)throw Error('PACKAGE_INCOMPLETE');const bundle=Buffer.concat(parts);if(createHash('sha256').update(bundle).digest('hex')!==args.expectedHash)throw Error('PACKAGE_HASH_MISMATCH');return {bytes:bundle,manifest:version.manifest as Record<string,unknown>};}
  }
  throw Error('PACKAGE_DOWNLOAD_LIMIT');
}
