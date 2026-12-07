import { useEffect, useRef, useState } from 'react';
import type { EditorFromTextArea } from 'codemirror';
import { t } from './i18n';

type Props = { file: string; text: string; readOnly: boolean; onChange(text: string): void; onSave(): void };

export function ProjectSourceEditor(props: Props) {
  const textarea = useRef<HTMLTextAreaElement>(null);
  const editor = useRef<EditorFromTextArea | undefined>(undefined);
  const searchInput = useRef<HTMLInputElement>(null);
  const modeButton = useRef<HTMLButtonElement>(null);
  const latest = useRef(props);
  latest.current = props;
  const [plain, setPlain] = useState(false);
  const [searchOpen, setSearchOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [notFound, setNotFound] = useState(false);

  function openSearch() {
    setSearchOpen(true); setNotFound(false);
    requestAnimationFrame(() => { searchInput.current?.focus(); searchInput.current?.select(); });
  }
  function closeSearch() {
    setSearchOpen(false);
    if (editor.current) editor.current.focus(); else textarea.current?.focus();
  }
  function find(previous = false) {
    if (!query) return;
    const cm = editor.current;
    const input = textarea.current!;
    const pos = cm ? cm.indexFromPos(cm.getCursor(previous ? 'from' : 'to')) : previous ? input.selectionStart : input.selectionEnd;
    const value = latest.current.text;
    let match = previous ? (pos ? value.lastIndexOf(query, pos - 1) : -1) : value.indexOf(query, pos);
    if (match < 0) match = previous ? value.lastIndexOf(query) : value.indexOf(query);
    setNotFound(match < 0);
    if (match < 0) return;
    if (cm) {
      cm.setSelection(cm.posFromIndex(match), cm.posFromIndex(match + query.length));
      cm.scrollIntoView(cm.posFromIndex(match), 36);
    } else {
      input.focus(); input.setSelectionRange(match, match + query.length);
    }
  }
  useEffect(() => {
    if (plain) return;
    let live = true;
    let observer: ResizeObserver | undefined;
    void import('./project-code-runtime').then(({ mountProjectCode }) => {
      if (!live || !textarea.current) return;
      const input = textarea.current;
      input.value = latest.current.text;
      const cm = mountProjectCode(input, props.file, latest.current.readOnly, openSearch, () => latest.current.onSave(), () => modeButton.current?.focus());
      editor.current = cm;
      cm.on('change', (instance, event) => { if (event.origin !== 'setValue') latest.current.onChange(instance.getValue()); });
      if (typeof ResizeObserver !== 'undefined') {
        observer = new ResizeObserver(() => cm.refresh());
        observer.observe(input.parentElement!);
      }
    }).catch(() => { if (live) setPlain(true); });
    return () => {
      live = false; observer?.disconnect();
      editor.current?.toTextArea(); editor.current = undefined;
    };
  }, [plain, props.file]);
  useEffect(() => {
    const cm = editor.current;
    if (!cm) return;
    if (cm.getValue() !== props.text) { cm.setValue(props.text); cm.clearHistory(); }
    cm.setOption('readOnly', props.readOnly);
  }, [props.text, props.readOnly]);
  return <>
    <div className="project-code-tools">
      <button type="button" onClick={openSearch}>{t('查找文本', 'Find in file')}</button>
      <button type="button" ref={modeButton} onClick={() => setPlain(value => !value)}>{plain ? t('代码模式', 'Code mode') : t('纯文本模式', 'Plain text')}</button>
    </div>
    {searchOpen && <div className="project-code-search" role="search">
      <input ref={searchInput} aria-label={t('查找文件内文本', 'Find text in file')} value={query} onChange={e => { setQuery(e.target.value); setNotFound(false); }}
        onKeyDown={e => { if (e.key === 'Enter') { e.preventDefault(); find(e.shiftKey); } else if (e.key === 'Escape') closeSearch(); }} />
      <button type="button" onClick={() => find(true)} aria-label={t('上一个匹配', 'Previous match')}>↑</button>
      <button type="button" onClick={() => find()} aria-label={t('下一个匹配', 'Next match')}>↓</button>
      <button type="button" onClick={closeSearch} aria-label={t('关闭查找', 'Close search')}>×</button>
      {notFound && <small role="status">{t('没有匹配', 'No matches')}</small>}
    </div>}
    <div className="project-code-surface"><textarea ref={textarea} aria-label={t('文件内容', 'File content')} autoCapitalize="off" spellCheck={false} wrap="off"
      readOnly={props.readOnly} value={props.text} onChange={event => props.onChange(event.currentTarget.value)}
      onKeyDown={e => {
        if (e.ctrlKey || e.metaKey) {
          if (e.key.toLowerCase() === 's') { e.preventDefault(); props.onSave(); }
          if (e.key.toLowerCase() === 'f') { e.preventDefault(); openSearch(); }
        }
      }} /></div>
  </>;
}
