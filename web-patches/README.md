# Multica 竖屏网页补丁

`portrait-web-v0.14.0.patch` 包含键盘避让及一至三期竖屏网页变更：列表与底部入口、滑动刷新、单列详情、状态和负责人选择以及两种全屏建单，应用于上游 Multica `v0.14.0`。仅希望在 Android 上打开一个现有 Multica 网页时，可以先只使用 Android 壳。

取得 [Multica 官方仓库](https://github.com/multica-ai/multica)后，在干净的 `v0.14.0` 工作树根目录执行（替换补丁路径）：

```sh
git apply --check /path/to/portrait-web-v0.14.0.patch
git apply /path/to/portrait-web-v0.14.0.patch
```

上游源码使用 Node.js 22+、pnpm 10.28.2；继续按该版本的 `SELF_HOSTING.md` 及 `SELF_HOSTING_ADVANCED.md` 配置与构建，不把服务地址写进本补丁。回退未提交的补丁时，先执行 `git apply --reverse --check /path/to/portrait-web-v0.14.0.patch`，再执行同一命令去掉 `--check`。已提交的改动用 `git revert`。

上游完整条款和原声明见[上游许可与声明](../docs/third-party/multica/)。
