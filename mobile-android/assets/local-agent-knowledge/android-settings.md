<!-- Adapted by AI Anywhere on 2026-12-09 from Mika knowledge/apps/android-settings/APP.md.
Source revision: 6b903941fca6ac5fe11b4deb40a1d5f72e219ea4.
Copyright 2026 wangzan101. Apache-2.0; see LICENSE and NOTICE.
Changes: omitted device identifiers and sensitive settings categories; retained general navigation facts. -->
# Android 设置常识

Android 系统设置的包名是 `com.android.settings`。

## 页面结构

首页通常是分类列表，顶部有搜索框。点进分类后是逐层的子页面和详情页。设置项的名称、分类和层级会随 Android 版本与手机厂商而不同，有的厂商还会增加自己的入口。

返回按钮的文字和样子随页面变化；是否回到设置首页，要看页面标题与结构。

## 查找与核对

- 顶部搜索框可以按设置项名称查找。
- Wi-Fi、蓝牙等开关的状态有时只通过颜色和位置表示，页面未必有明确的“开/关”文字。
- “关于手机”可以查看型号和系统版本。
- 点击开关会立即切换状态。只想知道当前状态时，应阅读状态文字或用户提供的画面，不能通过点击来试探。

这份资料只描述常见界面。手机 Agent 打开系统页面，只说明页面已打开；任何设置变更仍由该操作自己的权限与用户确认流程决定。
