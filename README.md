<p align="center">
    <img src="https://www.spiderflow.org/images/logo.svg" width="600">
</p>
<p align="center">
    <a target="_blank" href="https://www.oracle.com/technetwork/java/javase/downloads/index.html"><img src="https://img.shields.io/badge/JDK-25-green.svg" /></a>
    <a target="_blank" href="https://www.spiderflow.org"><img src="https://img.shields.io/badge/Docs-latest-blue.svg"/></a>
    <a target="_blank" href="https://github.com/ssssssss-team/spider-flow/releases"><img src="https://img.shields.io/github/v/release/ssssssss-team/spider-flow?logo=github"></a>
    <a target="_blank" href='https://gitee.com/ssssssss-team/spider-flow'><img src="https://gitee.com/ssssssss-team/spider-flow/badge/star.svg?theme=white" /></a>
    <a target="_blank" href='https://github.com/ssssssss-team/spider-flow'><img src="https://img.shields.io/github/stars/ssssssss-team/spider-flow.svg?style=social"/></a>
    <a target="_blank" href="LICENSE"><img src="https://img.shields.io/:license-MIT-blue.svg"></a>
    <a target="_blank" href="https://shang.qq.com/wpa/qunwpa?idkey=10faa4cf9743e0aa379a72f2ad12a9e576c81462742143c8f3391b52e8c3ed8d"><img src="https://img.shields.io/badge/Join-QQGroup-blue"></a>
</p>

[介绍](#介绍) | [特性](#特性) | [插件](#插件) | <a target="_blank" href="http://demo.spiderflow.org">DEMO站点</a> | <a target="_blank" href="https://www.spiderflow.org">文档</a> | <a target="_blank" href="https://www.spiderflow.org/changelog.html">更新日志</a> | [截图](#项目部分截图) | [其它开源](#其它开源项目) | [免责声明](#免责声明)

## 介绍
平台以流程图的方式定义爬虫,是一个高度灵活可配置的爬虫平台

## 特性
- [x] 支持Xpath/JsonPath/css选择器/正则提取/混搭提取
- [x] 支持JSON/XML/二进制格式
- [x] 支持多数据源、SQL select/selectInt/selectOne/insert/update/delete
- [x] 支持爬取JS动态渲染(或ajax)的页面
- [x] 支持代理
- [x] 支持自动保存至数据库/文件
- [x] 常用字符串、日期、文件、加解密等函数
- [x] 支持插件扩展(自定义执行器，自定义方法）
- [x] 任务监控,任务日志
- [x] 支持HTTP接口
- [x] 支持Cookie自动管理
- [x] 支持自定义函数

## 插件
- [x] [Selenium插件](https://gitee.com/ssssssss-team/spider-flow-selenium)
- [x] [Redis插件](https://gitee.com/ssssssss-team/spider-flow-redis)
- [x] [OSS插件](https://gitee.com/ssssssss-team/spider-flow-oss)
- [x] [Mongodb插件](https://gitee.com/ssssssss-team/spider-flow-mongodb)
- [x] [IP代理池插件](https://gitee.com/ssssssss-team/spider-flow-proxypool)
- [x] [OCR识别插件](https://gitee.com/ssssssss-team/spider-flow-ocr)
- [x] [电子邮箱插件](https://gitee.com/ssssssss-team/spider-flow-mailbox)

## 项目部分截图
### 爬虫列表
![爬虫列表](https://images.gitee.com/uploads/images/2020/0412/104521_e1eb3fbb_297689.png "list.png")
### 爬虫测试
![爬虫测试](https://images.gitee.com/uploads/images/2020/0412/104659_b06dfbf0_297689.gif "test.gif")
### Debug
![Debug](https://images.gitee.com/uploads/images/2020/0412/104741_f9e1190e_297689.png "debug.png")
### 日志
![日志](https://images.gitee.com/uploads/images/2020/0412/104800_a757f569_297689.png "logo.png")

## 其它开源项目
- [spider-flow-vue，spider-flow的前端](https://gitee.com/ssssssss-team/spider-flow-vue)
- [magic-api，一个以XML为基础自动映射为HTTP接口的框架](https://gitee.com/ssssssss-team/magic-api)
- [magic-api-spring-boot-starter](https://gitee.com/ssssssss-team/magic-api-spring-boot-starter)


## Docker 部署

### 构建并发布镜像

发布方在项目根目录执行以下命令，将示例镜像地址替换为实际仓库地址和版本标签。Dockerfile 使用 Maven 和 Temurin 25 构建应用，运行镜像使用 Temurin 25 JRE。推送前请使用有写入权限的账号登录镜像仓库。

```bash
docker build -t registry.example.com/your-namespace/spider-flow:0.6.4 .
docker push registry.example.com/your-namespace/spider-flow:0.6.4
```

### 启动服务

部署机需要 Docker 和 Docker Compose。将以下文件放到部署目录，并保留相对路径。

- `docker-compose.yaml`
- `docker/mysql-init.sh`
- `db/spiderflow.sql`

直接编辑 `docker-compose.yaml`，将 `spider-flow.image` 设置为已发布的镜像地址和标签。使用内置 MySQL 时，把 `MYSQL_PASSWORD` 和 `SPRING_DATASOURCE_PASSWORD` 改成同一个业务账号密码，再为 `MYSQL_ROOT_PASSWORD` 设置管理密码。使用私有仓库时，先通过 `docker login` 登录对应仓库。

```bash
mkdir -p ./data/spider ./data/mysql
docker compose up -d
docker compose ps
```

Java 进程使用容器启动用户运行，默认继承基础镜像的用户。可通过 Compose 的 `user` 指定 UID/GID，该用户需要能写入挂载的工作目录。接入外部 MySQL 时只需准备 `./data/spider`。

默认访问 `http://127.0.0.1:8088`。应用端口默认仅绑定宿主机回环地址，线上可由反向代理转发。MySQL 数据和 SpiderFlow 工作目录分别保存在 Compose 文件旁的 `./data/mysql` 和 `./data/spider`。内置 MySQL 首次启动时会创建空表。已有命名卷中的数据需要在切换前迁入对应目录。

日志集中保存在 `./data/spider/logs` 下。

- 应用日志为 `spider-flow.log`
- 新任务日志为 `<流程ID>/<任务ID>.log`
- 请求失败记录为 `<流程ID>/access_error.log`

已有任务日志仍可在页面查看和下载。

### 流程测试与节点调试

- 编辑器默认每个分页测试 2 页，每个循环最多取 10 条。点击“测试设置”可调整当前编辑器的上限，填 0 使用流程设置。正式任务沿用流程配置。
- 测试默认预览数据库入库、CSV、内置文件写入和下载。写入 SQL 显示语句并结束该分支。单条 SELECT、网络请求和自定义函数仍会执行。外部服务有副作用时请使用测试环境和只读数据源。“本次允许真实写入”仅作用于确认的测试。
- 选择请求、变量、提取、转换、条件分支、SQL、函数或输出节点，点击“节点调试 → 执行到此节点并保留输入”。在“运行轨迹”查看输入和输出。关闭测试窗口后可修改配置，再次点击“节点调试 → 仅执行此节点”。“从此节点继续执行”会使用当前记录沿下游连线运行，外层循环、分页和汇合状态需要从头测试。
- 每个编辑器连接仅保留最近一次指定节点的输入与 Cookie。采样和重放分别复制集合、映射、数组和 HTTP 响应等数据。单次快照按估算大小限制为 16 MiB，最大嵌套深度为 64 层。超限时请减少传入的变量或缩小输入样本。再次采样会覆盖之前的数据。断开连接、刷新页面或测试结束后连接空闲 10 分钟会释放快照。
- 选中节点并点击“变量”，可以搜索上游变量、查看最近的测试样本及定位来源。先将光标放到表达式编辑框，再点变量名即可插入。
- 普通循环按可用并发量补充任务。数字循环按需生成下标，集合和数组循环在开始时保存选中范围的元素引用，避免排序或增删改变本次遍历顺序。需要严格依次处理时选择“逐条”模式。请求节点配置了独立重试次数时，自动重试以该节点的条件和间隔为准，耗尽后按流程异常策略处理。
- “执行到此节点”只沿目标节点的上游依赖运行。编辑器测试的 URL 去重记录仅在当前运行期间有效。正式任务按流程保存去重记录。
- “全局配置 → XPath 表达式”默认使用标准 XPath。旧流程依赖 Xsoup 合并同一元素内多个直接文本节点的行为时，可以选择“兼容 0.6.2（Xsoup）”。数据提取节点继续使用标准 XPath。
- 同步 REST 任务与后台任务共用运行状态和停止入口。同步调用仍在请求内返回结果，异常处理沿用同步调用的返回方式。

### 升级已有部署

从 0.6.3 升级到 0.6.4 只需更新应用，数据库结构保持不变。

从 0.6.2 直接升级到 0.6.4 时，请先停用定时调度并等在途任务结束，备份数据库后向应用使用的数据库执行一次 [增量脚本](db/upgrade-0.6.3.sql)，再更新应用。脚本为 `sp_task` 增加 `result_status`。服务重启会释放内存中的暂停现场。新建实例使用包含此字段的完整建表脚本。历史记录保留原结束时间，任务列表显示“已结束”。

使用仓库提供的 Compose 部署时，可在项目目录执行以下命令。

```bash
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"' < db/upgrade-0.6.3.sql
```

在原部署目录将 `spider-flow.image` 改为目标版本的镜像地址，沿用已部署的数据库连接、监听端口和绑定挂载。拉取镜像并更新 SpiderFlow 应用容器。

```bash
docker compose pull spider-flow
docker compose up -d --no-deps spider-flow
docker compose ps spider-flow
```

| 环境变量 | 用途 |
| --- | --- |
| `ports` | 应用在宿主机的监听地址和端口 |
| `MYSQL_DATABASE`、`MYSQL_USER`、`MYSQL_PASSWORD`、`MYSQL_ROOT_PASSWORD` | Compose 内置 MySQL 的首次初始化参数 |
| `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD` | 覆盖应用的数据库连接 |
| `SPIDER_JOB_ENABLE` | 设为 `true` 后运行已启用且配置了 Cron 的流程，默认 `false` |
| `SPRING_MAIL_HOST`、`SPRING_MAIL_PORT`、`SPRING_MAIL_USERNAME`、`SPRING_MAIL_PASSWORD` | 邮件服务器和账号 |
| `SMTP_AUTH`、`SMTP_SSL_ENABLE`、`SMTP_STARTTLS_ENABLE` | SMTP 认证和加密模式。常见配置为 465 端口启用 SSL，或 587 端口启用 STARTTLS |
| `TZ`、`JAVA_TOOL_OPTIONS` | 容器时区和 JVM 参数 |
| `LOGGING_LEVEL_ROOT` | 应用日志级别，默认 `INFO`。设为 `DEBUG` 可查看脚本的 `console.debug()` |

使用已有 MySQL 时，直接修改 `spider-flow.environment` 下的三项 `SPRING_DATASOURCE_*`，确认目标库已有 SpiderFlow 表结构，再单独启动应用。

```bash
docker compose up -d --no-deps spider-flow
```

定时任务、线程数、时区、JVM 参数和 SMTP 属于可选项。按需在 `docker-compose.yaml` 取消对应行的注释并修改示例值，再重新执行启动命令应用配置。

## 免责声明
请勿将`spider-flow`应用到任何可能会违反法律规定和道德约束的工作中，请友善使用`spider-flow`，遵守蜘蛛协议，不要将`spider-flow`用于任何非法用途。如您选择使用`spider-flow`即代表您遵守此协议，作者不承担任何由于您违反此协议带来任何的法律风险和损失，一切后果由您承担。
