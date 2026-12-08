# Ame Benchmark

通过 **Firebase Test Lab（云端 Pixel 6+ 真机 ODPM 硬件功耗轨）** 自动对比 `Ame-Player` 旧版（`release-0.7`）与最新优化构建的真实功耗与帧率表现。

## 一次配置步骤

1. 在 Google Cloud / Firebase 控制台（项目 `hana-d01f4`）启用 **Cloud Testing API** 与 **Cloud Tool Results API**。
2. 创建一个 Service Account，授予 **Firebase Test Lab Admin**（或 `Cloud Test Lab Admin` + `Storage Admin`）权限并导出 JSON 密钥。
3. 在本仓库 **Settings → Secrets and variables → Actions** 中添加：
   - `GCP_SA_KEY`：上述 Service Account JSON 内容。
   - `GH_READ_TOKEN`：具有 `actions:read` 权限的 GitHub Token（用于跨仓库拉取 `Ame-Player` 最新 Action 签名产物）。
4. 进入 **Actions → Firebase Test Lab Power Benchmark → Run workflow** 即可自动完成编译、云端真机测试与 Markdown 对比报告生成。
