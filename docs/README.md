# 文档导航

本目录存放 v2rayNG 仓库文档。

## 入口

- [AGENT.md](../AGENT.md)：仓库权威指南，包含项目结构、构建与测试命令、架构和编码约定。修改代码前先读，并按任务进入对应规范。
- [项目规范索引](project-rules/README.md)：按领域查阅 Compose、数据层、协程、Hilt、多进程等规则；源码与文档冲突时以源码为准。
- [项目 README](../README.md)：面向用户的项目介绍、下载和开发入口。

## 维护约定

- `AGENT.md` 是唯一的仓库级 Agent 工程指南；具体领域规则放在 `project-rules/`，避免重复维护。
- 版本、SDK 和构建配置以 `V2rayNG/gradle/libs.versions.toml`、Gradle 构建脚本及源码为准；文档中的摘要应随配置变更同步更新。
- 改动架构或行为时，检查相关项目规范和本导航中的入口链接是否仍然有效。
