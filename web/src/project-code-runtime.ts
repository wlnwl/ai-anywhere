import CodeMirror from 'codemirror';
import 'codemirror/lib/codemirror.css';
import 'codemirror/mode/javascript/javascript';
import 'codemirror/mode/python/python';
import 'codemirror/mode/xml/xml';
import 'codemirror/mode/css/css';
import 'codemirror/mode/htmlmixed/htmlmixed';
import 'codemirror/mode/markdown/markdown';
import 'codemirror/mode/yaml/yaml';
import 'codemirror/mode/shell/shell';
import 'codemirror/mode/clike/clike';
import 'codemirror/mode/go/go';
import 'codemirror/mode/rust/rust';

const modes: Record<string, string> = {
  js: 'javascript', mjs: 'javascript', cjs: 'javascript', jsx: 'javascript', ts: 'text/typescript', tsx: 'text/typescript',
  json: 'application/json', css: 'css', scss: 'text/x-scss', less: 'text/x-less', html: 'htmlmixed', htm: 'htmlmixed',
  xml: 'xml', svg: 'xml', md: 'markdown', py: 'python', yaml: 'yaml', yml: 'yaml', sh: 'shell', bash: 'shell',
  c: 'text/x-csrc', h: 'text/x-csrc', cpp: 'text/x-c++src', hpp: 'text/x-c++src', cs: 'text/x-csharp',
  java: 'text/x-java', go: 'go', rs: 'rust'
};

export function mountProjectCode(input: HTMLTextAreaElement, file: string, readOnly: boolean, search: () => void,
  save: () => void, escape: () => void) {
  return CodeMirror.fromTextArea(input, {
    mode: modes[file.split('.').pop()?.toLowerCase() ?? ''] ?? 'text/plain',
    theme: 'aianywhere', lineNumbers: true, lineWrapping: false, readOnly, tabSize: 4, indentUnit: 2,
    viewportMargin: 8, screenReaderLabel: input.getAttribute('aria-label') ?? '',
    extraKeys: {
      'Ctrl-S': save, 'Cmd-S': save, 'Ctrl-F': search, 'Cmd-F': search, Esc: escape,
      Tab: cm => cm.execCommand(cm.somethingSelected() ? 'indentMore' : 'insertSoftTab'), 'Shift-Tab': 'indentLess',
    },
  });
}
