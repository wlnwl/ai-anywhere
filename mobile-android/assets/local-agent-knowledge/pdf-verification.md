<!-- Adapted by AI Anywhere on 2026-12-09 from Mika skills/documents/SKILL.md.
Source revision: 6b903941fca6ac5fe11b4deb40a1d5f72e219ea4.
Copyright 2026 wangzan101. Apache-2.0; see LICENSE and NOTICE.
Changes: extracted non-executable verification advice; omitted script, Python and file-operation steps. -->
# PDF 文字与页码核对

这份资料提供核对方法，不提供 PDF 解析、OCR、拆分、合并或解密工具。当前模型只能基于已经取得的文字、页码及用户提供的页面内容进行判断。

## 核对要点

- 区分文字型 PDF 与扫描图片型 PDF。没有提取到文字，不代表原页没有内容。
- 表格、多栏排版提取出的顺序可能混乱；引用表格数字前需要对照原页，无法对照时要说明限制。
- 引用时保留可核实的原始页码。不要把当前文本的段落编号当成 PDF 页码。
- 用户只提供部分页面时，结论仅覆盖这些页面，不声称已读完整份文件。
- 对照原文核实文字、数字和页码，不补写不可见部分。

如果文档有密码而用户没有提供可读内容，或者用户尚未决定保留哪些页、使用什么顺序，应先请用户提供可用文本或明确需求。
