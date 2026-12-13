# Toonflow 画布与 3D 导演台本地预览

这个目录同时包含工作台编辑器的构建入口和早期隔离预览。3D 场景编辑器、取景窗、演绎时间轴，以及 `vendor/canvas/` 中的画布自动排列和节点树逻辑，来自 Toonflow-app 固定提交 `4c38a988cf15864603b322baa1cf23be2e4f1bad`。画布节点和提示词编辑入口用同一套 Vue Flow 适配剧智创的剧集和分镜。

正式工作台入口是 `workbench.mjs`。主站构建时把编辑器输出到 `/toonflow-editors/`，由现有 React 分镜页按需加载。剧集/分镜、提示词、布局、场景和截图均走剧智创的后端；无需 Toonflow 服务。布局和 3D 场景存档使用迁移 V233。以下 4178 端口只用于早期隔离预览，不连接项目后端。

## 启动

在项目根目录执行：

```powershell
npm --prefix frontend/previews/toonflow ci
npm --prefix frontend/previews/toonflow run dev
```

然后打开 <http://127.0.0.1:4178/>。示例分镜、画布位置、提示词、每镜场景和导演台截图都保存在当前浏览器的 `localStorage` 中；清理站点数据即可恢复示例初始状态。

## 验收路径

- 分镜页的「本集画布」打开当前集的无限画布，节点拖动、提示词编辑和返回分镜会保持同步。
- 每个分镜的「3D导演台 Beta」打开该分镜独立场景。可摆放基础人物/道具、调整视图和机位、播放时间轴，并用右上角「截图回分镜」把当前画面写回对应分镜的参考图。

3D 首版使用内置基础素材，外部 GLB、AI 生成和视频导出不在本次范围。上游许可见 `LICENSE.toonflow`，素材和第三方声明见 `vendor/truman/NOTICE.md`。
