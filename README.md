# trime-ime

同文输入法自制主题。基于开源同文输入法（Trime）+ 万象拼音，
主题按参考截图实测参数（吸色、量距、叠图）配置。

## 内容
- `theme/` 主题配置（键盘布局、配色、工具栏、候选栏、深色模式）
- `icons/` 工具栏六图标及绘制脚本
- `patches/` Trime 官方 v3.3.13 源码补丁（默认开跟随系统深浅/震动/声音、工具栏图标染色）
- `dict/` 自定义词条（含 𲰼，拼音 ta）
- `scripts/` 预览渲染脚本
- `docs/` 截图实测参数

## 不进仓库
APK、词库预编译 bin、字体文件、签名密钥均不进仓库（见 .gitignore）。
词库来自万象拼音上游；字体 MiSans 为小米免费商用字体，版权归小米，
使用时需注明 MiSans；𲰼 字形由霞鹜文楷轻便版兜底显示。

## 构建
1. 克隆 Trime 官方 v3.3.13，打 `patches/trime-stable.patch`
2. 编译 arm64 release
3. 把主题、万象方案/词库、字体、图标并入 assets/shared，更新 checksums 后签名
