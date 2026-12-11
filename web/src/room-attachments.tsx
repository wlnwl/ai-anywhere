import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { CollabRoomMessage } from '../../src/shared/collaboration';
import { ROOM_ATTACHMENT_MAX_BYTES, ROOM_ATTACHMENT_MAX_PER_MESSAGE, type RoomAttachment, type RoomAttachmentGrant } from '../../src/shared/room-attachments';
import { sha256 } from '@noble/hashes/sha2.js';
import { bytesToHex } from '@noble/hashes/utils.js';
import { dateLocale, t } from './i18n';
import './room-attachments.css';

export type RoomAttachmentRequest = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
export type AttachmentAccess = (suffix?: string, init?: RequestInit) => Promise<Response>;

export function useRoomAttachmentAccess(projectId: string, request?: RoomAttachmentRequest): AttachmentAccess | undefined {
  const cached = useRef<RoomAttachmentGrant | undefined>(undefined);
  return request ? async (suffix = '', init = {}) => {
    async function open() {
      if (cached.current?.url !== '/api/room-attachments/' + projectId || cached.current.expiresAt <= Date.now() + 10_000) {
        cached.current = await request!<RoomAttachmentGrant>('collab.roomAttachmentGrant', { projectId });
      }
      const grant = cached.current;
      if (grant.url !== '/api/room-attachments/' + projectId) throw new Error('room_attachment_unavailable');
      const headers = new Headers(init.headers);
      headers.set('Authorization', 'Bearer ' + grant.token);
      return fetch(grant.url + suffix, { ...init, headers, redirect: 'error' });
    }
    let response = await open();
    if (response.status === 401) {
      cached.current = undefined;
      response = await open();
    }
    if (!response.ok) {
      const error = await response.json().catch(() => null);
      throw new Error(typeof error?.error === 'string' ? error.error : 'room_attachment_unavailable');
    }
    return response;
  } : undefined;
}

function sizeLabel(bytes: number) {
  return bytes >= 1024 * 1024 ? (bytes / (1024 * 1024)).toFixed(1) + ' MB' :
    bytes >= 1024 ? Math.ceil(bytes / 1024) + ' KB' : bytes + ' B';
}

function attachmentError(error: unknown) {
  switch (error instanceof Error ? error.message : '') {
    case 'room_attachment_integrity': return t('文件大小或 SHA-256 校验失败，已阻止下载。请刷新后重试。', 'Size or SHA-256 verification failed. The download was blocked. Refresh and retry.');
    case 'room_attachment_too_large': return t('文件超过 8 MB。', 'The file exceeds 8 MB.');
    case 'room_attachment_project_full': return t('项目附件空间已满。', 'The project attachment limit was reached.');
    case 'room_attachment_name_invalid': return t('文件名无法使用。请重命名后重试。', 'Rename the file and try again.');
    default: return t('附件传输失败，请重试。', 'The file transfer failed. Try again.');
  }
}

export function RoomAttachmentPicker({ access, files, add, remove, busy, uploading, setUploading }: {
  access: AttachmentAccess;
  files: RoomAttachment[];
  add: (file: RoomAttachment) => void;
  remove: (id: string) => void;
  busy: boolean;
  uploading: boolean;
  setUploading: (value: boolean) => void;
}) {
  const [error, setError] = useState('');
  const [progress, setProgress] = useState('');
  const [failed, setFailed] = useState<File[]>([]);
  const picker = useRef<HTMLInputElement>(null);
  const transfer = useRef<AbortController | null>(null);
  const uploadIds = useRef(new WeakMap<File, string>());
  useEffect(() => () => transfer.current?.abort(), []);

  async function upload(selected: File[]) {
    if (!selected.length || busy || transfer.current) return;
    const controller = new AbortController();
    transfer.current = controller;
    setError('');
    setUploading(true);
    try {
      if (files.length + selected.length > ROOM_ATTACHMENT_MAX_PER_MESSAGE) {
        setError(t('每条消息最多添加 8 个附件。', 'Attach up to 8 files per message.'));
        return;
      }
      setFailed(previous => previous.filter(file => !selected.includes(file)));
      for (const [index, file] of selected.entries()) {
        setProgress(t('正在上传', 'Uploading') + ' ' + (index + 1) + '/' + selected.length + ' · ' + file.name);
        try {
          if (file.size > ROOM_ATTACHMENT_MAX_BYTES) throw new Error('room_attachment_too_large');
          const id = uploadIds.current.get(file) ?? crypto.randomUUID();
          uploadIds.current.set(file, id);
          const response = await access('', { method: 'POST', signal: controller.signal, body: file,
            headers: { 'Content-Type': 'application/octet-stream', 'X-Attachment-Name': encodeURIComponent(file.name), 'X-Attachment-Id': id } });
          const { attachment }: { attachment: RoomAttachment } = await response.json();
          controller.signal.throwIfAborted();
          add(attachment);
        } catch (reason) {
          if (controller.signal.aborted) {
            setFailed(previous => [...previous, ...selected.slice(index)]);
            break;
          }
          setError(file.name + ' · ' + attachmentError(reason));
          if (file.size <= ROOM_ATTACHMENT_MAX_BYTES) setFailed(previous => [...previous, file]);
        }
      }
    } finally {
      transfer.current = null;
      setProgress('');
      setUploading(false);
    }
  }

  return <div className="room-attachment-picker" onDragOver={event => {
    if (event.dataTransfer.types.includes('Files')) {
      event.preventDefault();
      event.dataTransfer.dropEffect = busy || uploading ? 'none' : 'copy';
    }
  }} onDrop={event => {
    if (!event.dataTransfer.files.length) return;
    event.preventDefault();
    void upload(Array.from(event.dataTransfer.files));
  }}>
    <button type="button" disabled={busy || uploading || files.length >= ROOM_ATTACHMENT_MAX_PER_MESSAGE} onClick={() => picker.current?.click()}>
      {t('添加附件', 'Attach files')}
    </button>
    <span className="collab-meta room-drop-label">{t('或将文件拖到这里', 'or drop files here')}</span>
    <input ref={picker} type="file" multiple hidden onChange={event => {
      const input = event.currentTarget;
      void upload(Array.from(input.files ?? []));
      input.value = '';
    }} />
    {progress && <span role="status">{progress} <button type="button" onClick={() => transfer.current?.abort()}>{t('取消上传', 'Cancel upload')}</button></span>}
    {error && <span role="alert" className="collab-error">{error}</span>}
    {!uploading && failed.length > 0 && <ul className="room-attachments" aria-label={t('待重试附件', 'Attachments to retry')}>
      {failed.map((file, index) => <li key={`${file.name}:${file.lastModified}:${index}`}>
        <span>{file.name}</span><small>{sizeLabel(file.size)}</small>
        <button type="button" disabled={busy || files.length >= ROOM_ATTACHMENT_MAX_PER_MESSAGE} onClick={() => void upload([file])}>{t('重试上传', 'Retry upload')}</button>
        <button type="button" disabled={busy} onClick={() => setFailed(previous => previous.filter((_, i) => i !== index))}>{t('移除', 'Remove')}</button>
      </li>)}
    </ul>}
    {!!files.length && <ul aria-label={t('待发送附件', 'Draft attachments')} className="room-attachments">
      {files.map(file => <li key={file.id}><span title={file.name}>{file.name}</span><small>{sizeLabel(file.size)}</small>
        <button type="button" disabled={busy} aria-label={t('移除附件 ', 'Remove attachment ') + file.name} onClick={() => remove(file.id)}>
          {t('移除', 'Remove')}
        </button></li>)}
    </ul>}
  </div>;
}

// Keep peak memory bounded for large APKs. No object URL or preview is created before validation.
export async function verifyAttachment(blob: Blob, file: Pick<RoomAttachment, 'size' | 'sha256'>, signal: AbortSignal) {
  if (blob.size !== file.size) throw Error('room_attachment_integrity');
  const digest = sha256.create();
  const chunk = 2 * 1024 * 1024;
  for (let offset = 0; offset < blob.size; offset += chunk) {
    signal.throwIfAborted();
    digest.update(new Uint8Array(await blob.slice(offset, offset + chunk).arrayBuffer()));
  }
  signal.throwIfAborted();
  if (bytesToHex(digest.digest()) !== file.sha256) throw Error('room_attachment_integrity');
}

// Keep only in-memory chunks for the active attachment. Closing the view or
// changing account discards them. Every resume still needs a live project grant.
export type DownloadProgress = { chunks: Blob[]; size: number };

function resetDownload(progress: DownloadProgress) {
  progress.chunks = [];
  progress.size = 0;
}

export async function readAttachment(access: AttachmentAccess, file: RoomAttachment, progress: DownloadProgress,
  signal: AbortSignal, update: (bytes: number) => void) {
  const offset = progress.size;
  const response = await access('/' + file.id, { signal, headers: offset ? { Range: 'bytes=' + offset + '-', 'If-Range': '"' + file.sha256 + '"' } : {} });
  if (response.status === 200) {
    // Older relays ignore Range. Never append a full response to the existing prefix.
    resetDownload(progress);
  } else if (response.status !== 206 || !offset ||
      response.headers.get('Content-Range') !== 'bytes ' + offset + '-' + (file.size - 1) + '/' + file.size) {
    resetDownload(progress);
    await response.body?.cancel();
    throw Error('room_attachment_integrity');
  }
  const reader = response.body?.getReader();
  if (!reader) throw Error('room_attachment_unavailable');
  let last = progress.size;
  let pending: Uint8Array<ArrayBuffer>[] = [];
  function flush() {
    if (pending.length) {
      progress.chunks.push(new Blob(pending));
      pending = [];
    }
  }
  try {
    while (true) {
      signal.throwIfAborted();
      const { done, value } = await reader.read();
      if (done) break;
      if (progress.size + value.byteLength > file.size) {
        pending = [];
        resetDownload(progress);
        await reader.cancel();
        throw Error('room_attachment_integrity');
      }
      pending.push(value);
      progress.size += value.byteLength;
      if (progress.size - last >= 512 * 1024) {
        flush();
        last = progress.size;
        update(last);
      }
    }
  } finally {
    flush();
    reader.releaseLock();
    update(progress.size);
  }
  if (progress.size !== file.size) throw Error('room_attachment_unavailable');
  const blob = new Blob(progress.chunks, { type: /\.apk$/i.test(file.name) ?
    'application/vnd.android.package-archive' : 'application/octet-stream' });
  resetDownload(progress);
  await verifyAttachment(blob, file, signal);
  return blob;
}

function RoomAttachmentItem({ file, access, source }: { file: RoomAttachment; access?: AttachmentAccess; source?: ReactNode }) {
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [bytes, setBytes] = useState(0);
  const [downloaded, setDownloaded] = useState(false);
  const progress = useRef<DownloadProgress>({ chunks: [], size: 0 });
  const [preview, setPreview] = useState<{ image: string } | { text: string }>();
  const transfer = useRef<AbortController | null>(null);
  const imageMime = /\.(png|jpe?g|gif|webp)$/i.exec(file.name)?.[1].replace(/^jpg$/i, 'jpeg').toLowerCase();
  const previewText = file.size <= 128 * 1024 && /\.(txt|log|md|csv|json)$/i.test(file.name);
  useEffect(() => () => { if (preview && 'image' in preview) URL.revokeObjectURL(preview.image); }, [preview]);
  useEffect(() => () => transfer.current?.abort(), []);

  async function open(wantsPreview: boolean) {
    if (!access || busy) return;
    if (wantsPreview && preview) { setPreview(undefined); return; }
    const controller = new AbortController();
    transfer.current = controller;
    setBusy(true);
    setError('');
    setDownloaded(false);
    try {
      const blob = await readAttachment(access, file, progress.current, controller.signal, setBytes);
      if (wantsPreview && imageMime) {
        setPreview({ image: URL.createObjectURL(blob.slice(0, blob.size, 'image/' + imageMime)) });
      } else if (wantsPreview && previewText) {
        setPreview({ text: await blob.text() });
      } else {
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = file.name;
        document.body.append(link);
        link.click();
        setDownloaded(true);
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      }
    } catch (reason) { if (!controller.signal.aborted) setError(attachmentError(reason)); }
    finally { transfer.current = null; setBusy(false); setBytes(progress.current.size); }
  }

  return <li className="room-attachment-item"><span title={file.name}>{file.name}</span><small>{sizeLabel(file.size)}</small>
    {busy ? <>
      <small>{bytes === file.size ? t('校验中…', 'Verifying…') : Math.floor(100 * bytes / file.size) + '%'}</small>
      <button type="button" onClick={() => transfer.current?.abort()}>{t('暂停', 'Pause')}</button>
    </> : access && <>
      {(imageMime || previewText) && <button type="button" aria-expanded={!!preview} onClick={() => void open(true)}>
        {preview ? t('收起', 'Hide') : t('预览', 'Preview')}
      </button>}
      <button type="button" onClick={() => void open(false)}>{bytes > 0
        ? t('续传', 'Resume') + ' · ' + Math.floor(100 * bytes / file.size) + '%' : t('下载', 'Download')}</button>
    </>}
    {downloaded && <span className="room-download-status" role="status">{/\.apk$/i.test(file.name) && /Android/i.test(navigator.userAgent)
      ? t('校验通过。下载完成后，在浏览器下载列表中点开 APK，按系统提示安装。', 'Verified. When the download completes, open this APK in Downloads to install it.')
      : t('SHA-256 校验通过，已提交浏览器下载。', 'SHA-256 verified. Download sent to your browser.')}</span>}
    {source}
    {error && <span role="alert" className="collab-error">{error}</span>}
    {preview && ('image' in preview ? <img src={preview.image} alt={file.name} /> : <pre>{preview.text}</pre>)}
  </li>;
}

export function RoomAttachmentList({ files, access, useInTask }: { files: RoomAttachment[]; access?: AttachmentAccess; useInTask?(file: RoomAttachment): void }) {
  return <ul className="room-attachments" aria-label={t('消息附件', 'Message attachments')}>
    {files.map(file => <RoomAttachmentItem key={file.id} file={file} access={access} source={useInTask &&
      <button type="button" onClick={() => useInTask(file)}>{t('用于任务', 'Use in a task')}</button>} />)}
  </ul>;
}

const historyPageSize = 20;
const sharedAt = new Intl.DateTimeFormat(dateLocale, { dateStyle: 'medium', timeStyle: 'short' });

export function RoomAttachmentHistory({ id, messages, access, jump, close, useInTask }: {
  id: string; messages: CollabRoomMessage[]; access?: AttachmentAccess; jump(messageId: string): void; close(): void; useInTask?(file: RoomAttachment): void;
}) {
  const [query, setQuery] = useState('');
  const [limit, setLimit] = useState(historyPageSize);
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { heading.current?.focus(); }, []);
  const filter = query.normalize('NFKC').trim().toLowerCase();
  const matches = messages.flatMap(message => (message.attachments ?? [])
    .filter(file => file.name.normalize('NFKC').toLowerCase().includes(filter))
    .map(file => ({ file, message }))).sort((a, b) => b.message.createdAt - a.message.createdAt);

  return <section className="room-file-browser" id={id} aria-labelledby={id + '-title'} onKeyDown={event => {
    if (event.key === 'Escape' && !event.nativeEvent.isComposing) { event.preventDefault(); close(); }
  }}>
    <header><h4 id={id + '-title'} ref={heading} tabIndex={-1}>{t('附件历史', 'Attachment history')}</h4>
      <button type="button" onClick={close}>{t('返回聊天', 'Back to chat')}</button></header>
    <label htmlFor={id + '-search'}>{t('搜索文件名', 'Search filenames')}</label>
    <input id={id + '-search'} type="search" value={query} onChange={event => {
      setQuery(event.currentTarget.value); setLimit(historyPageSize);
    }} />
    <p role="status">{matches.length ? t(`共 ${matches.length} 条附件记录`, matches.length === 1 ? '1 attachment' : `${matches.length} attachments`) :
      filter ? t('没有匹配的文件名。', 'No filenames match your search.') : t('房间消息中还没有附件。', 'No files have been shared in this room.')}</p>
    {!!matches.length && <ul className="room-attachments">{matches.slice(0, limit).map(({ file, message }) =>
      <RoomAttachmentItem key={message.id + '/' + file.id} file={file} access={access} source={
        <div className="room-file-source"><span>{message.authorName}</span>
          <time dateTime={new Date(message.createdAt).toISOString()}>{sharedAt.format(message.createdAt)}</time>
          <button type="button" onClick={() => jump(message.id)}>{t('查看原消息', 'Go to message')}</button>
          {useInTask && <button type="button" onClick={() => useInTask(file)}>{t('用于任务', 'Use in a task')}</button>}
        </div>} />)}</ul>}
    {limit < matches.length && <button type="button" onClick={() => setLimit(limit + historyPageSize)}>
      {t('显示更多附件', 'Show more attachments')}</button>}
  </section>;
}
