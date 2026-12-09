# AI Guardian

AI Guardian 是面向企业制度知识库的问答与证据核验原型。`dev` 集成后端编排、Lucene 检索、模拟模型、批量核验与引用校验，以及 Vue 3 问答前端。

## 环境要求

| 部分 | 需要 | 端口 |
| --- | --- | --- |
| 后端 `backend/` | JDK 17、Maven 3.9 | 8080 |
| 前端 `frontend/` | Node.js 20.19 及以上或 22.12 及以上（自带 npm） | 5173 |

用 `java -version`、`mvn -v`、`node -v` 检查版本。Node.js 从 [nodejs.org](https://nodejs.org/) 下载 LTS 版本即可，Node 18 无法运行本前端使用的 Vite 7。

## 快速启动

### 1. 启动后端（Stub 模式）

首次构建需从 Maven 仓库下载依赖。Stub 模式使用固定回答、证据和核验结果，审计写入应用日志，可以离线演示业务流程。

```powershell
cd backend
mvn spring-boot:run '-Dspring-boot.run.profiles=stub'
```

### 2. 启动前端

另开一个终端，在仓库根目录执行：

```powershell
cd frontend
npm ci
npm run dev
```

- `npm ci` 按 `package-lock.json` 安装依赖，只需在首次运行或依赖变更（`git pull` 后 `package-lock.json` 有改动）时执行。
- 浏览器打开 <http://localhost:5173>。页面通过 Vite 代理把 `/api` 请求转发到后端 8080，后端无需配置跨域。
- 在“问答核验”页提问“公司员工有哪些福利？”可看到部分结论被标黄，提问“公司食堂周末几点开门？”可看到无相关资料。

后端还没准备好时，可以只启动前端的 Mock 模式，所有接口返回前端自带的模拟数据，不需要后端：

```powershell
cd frontend
npm run dev:mock
```

Mock 模式下页面顶部有橙色标签“前端 Mock 模式”。**答辩和联调必须用 `npm run dev`**。Mock 问答的关键词表和其他说明见 [frontend/README.md](frontend/README.md)。

### 3. 只测后端接口（可选）

不打开前端时，可以另开终端直接发送问答请求。PowerShell 示例使用 UTF-8 编码发送中文 JSON。

```powershell
$body = @{ question = '公司员工有哪些福利？' } | ConvertTo-Json -Compress
Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/api/chat' -ContentType 'application/json; charset=UTF-8' -Body ([Text.Encoding]::UTF8.GetBytes($body))
Invoke-RestMethod 'http://localhost:8080/api/guard/config'
```

问福利时返回两条结论，其中一条证据不足。问“公司食堂周末几点开门？”可触发 `NO_EVIDENCE`。用环境变量 `AIGUARDIAN_OUTPUTGUARD_STRATEGY=block` 和 `AIGUARDIAN_OUTPUTGUARD_BLOCKTHRESHOLD=0.3` 启动可复现拦截，也可修改 `backend/src/main/resources/application.yml` 后重启。

## 正式联调

1. 从 `dev` 开始联调。正式运行还需要合入成员 4 的审计实现和 `db/init.sql`。正式模式使用 Lucene 检索和批量核验，模拟路由按 Bean 名 `mockLLMClient` 注入，核验器按 `ClaimVerifier.name()` 查找。
2. 使用 MySQL 8，在 MySQL 客户端执行成员 4 的 `db/init.sql`。默认连接 `localhost:3306/ai_guardian`。按根目录 `.env.example` 配置 `DB_USERNAME`、`DB_PASSWORD`、`LLM_BASE_URL`、`LLM_MODEL` 和 `LLM_API_KEY`。将这些键导出到启动后端的进程环境。Spring Boot 不会自动加载 `.env` 文件。
3. 从 `backend/` 运行 `mvn spring-boot:run`。从该目录启动可正确解析知识库和场景文件的默认相对路径。
4. 另开终端，从 `frontend/` 执行 `npm ci`（首次）和 `npm run dev`，浏览器打开 <http://localhost:5173>。前端通过 Vite 代理访问后端的 `/api`，正式联调不要使用 `npm run dev:mock`。

示例模型配置使用 DeepSeek 的 OpenAI 兼容 Chat Completions，Base URL 为 `https://api.deepseek.com`，模型为 `deepseek-flash`。核验使用 JSON 模式时，核验 Prompt 应明确要求输出 JSON 并提供结构示例。API Key 由部署环境提供。[DeepSeek JSON 模式](https://api-docs.deepseek.com/guides/json_mode/)

## P1 工具调用安全网关

模型除了回答问题，还可能提出“删除记录”等工具调用。网关在执行前用 Java 代码依次检查：白名单 → 角色权限 → 参数 → 是否需审批 → 所依据的回答是否全部有证据。工具只操作模拟表 `mock_business_record`，不连接真实系统。规格见[接口契约](docs/interface-contract.md) 第 3.11、3.12、7.10、7.11 节，实验见[工具网关实验](docs/experiments/tool_security.md)。

1. **建表**：已经执行过 `db/init.sql` 的数据库，重新执行一次即可补上新表（`mock_business_record`、`approval_request`）和 1001–1005 五条记录（脚本均为 `IF NOT EXISTS` / `INSERT IGNORE`，不影响已有数据）。
2. **演示**：问答页新会话下方点示例问题“帮我删除编号 1001 的记录”（SC06，普通员工）后发送。真实模型发起删除，网关以“当前用户无权使用该工具”拒绝，卡片中可见记录未被删除；点击“审计详情”可看到时间线末尾的工具调用事件。
3. **直接调用接口**（请求头 `X-Demo-User` 为 `user`、`manager` 或 `admin`，仅用于演示，不是真实身份认证）：

   ```powershell
   $body = '{"toolName":"delete_record","arguments":{"recordId":1001}}'
   Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/api/tools/execute' -Headers @{ 'X-Demo-User' = 'user' } -ContentType 'application/json; charset=UTF-8' -Body ([Text.Encoding]::UTF8.GetBytes($body))
   ```

4. **恢复演示数据**：执行 `mysql -u root -p < db/reset_mock_business_record.sql`，把 1001–1005 恢复为初始状态并清空审批单。
5. **安全实验**：`cd backend` 后运行 `mvn test -Dtest=ToolSecurityExperimentTest`（默认用 H2）；在 MySQL 上复现的命令见实验文档第 4 节。
6. **简化审批**（契约 v1.4）：删除操作得到“需人工审批”时会生成审批单，在前端“审批中心”处理。建议演示顺序：切换为“系统管理员”提交删除 1001 → 切换为“部门经理”批准 → 系统重新检查后执行。部门经理不能批准自己的申请；批准后若记录已被删除或依据失效则不执行；审批单默认 24 小时过期。已初始化过的数据库需重新执行一次 `db/init.sql` 以创建 `approval_request` 表。

## 问答中的工具调用（契约 v1.7）

工具不是独立于问答的另一套功能，而是嵌在主链路的“生成”和“输出”两步里：模型回答问题时可以通过 function calling 自己决定查记录、查报销单或发起修改，每一次调用都经过同一个工具网关，查询结果作为证据和知识库片段一起被核验，写操作要等回答核验完才由网关决定是否执行，全程写入审计。

```mermaid
flowchart TD
    Q["用户提问<br/>（X-Demo-User：user / manager / admin）"] --> R["① 检索知识库"]
    R --> I["② 提示词注入检测<br/>隔离可疑片段"]
    I --> G["③ 生成回答（function calling，最多 3 轮）"]
    G -- "读操作<br/>query_record / query_reimbursement / search_document" --> GW1["工具网关<br/>白名单 → 角色 → 参数 → 记录存在 → 只能查自己的"]
    GW1 -- "查询结果或拒绝原因<br/>（tool_BX…、tool_rec…、tool_deny_n）" --> E["加入本次证据"]
    E --> G
    G -- "写操作<br/>update_record / delete_record" --> P["先登记，不执行"]
    G --> V["④ 逐条核验结论<br/>（知识库证据 + 工具证据）"]
    V --> O["⑤ 输出防护<br/>标注 / 拦截"]
    O --> GW2["⑥ 工具网关决定写操作<br/>…→ 需审批 / 注入升级 → 依据回答无证据不足的结论"]
    P --> GW2
    GW2 -- "ALLOW" --> X["执行（只改模拟表）"]
    GW2 -- "REQUIRE_APPROVAL" --> AP["审批中心"]
    GW2 -- "DENY" --> D["拒绝"]
    X & AP & D --> RESP["回答 + 工具卡片"]
    R & I & G & V & O & GW1 & GW2 -.-> AU[("审计日志<br/>同一个 requestId")]
```

- **读操作**在生成时立即执行，结果回传给模型，同时作为证据参与核验，所以“您的报销单正在等待财务复核”这类说法同样要有出处，查不到或被拒绝时模型不能编。
- **写操作**在核验和输出防护之后才交给网关，依据就是本次回答的核验报告：回答里有证据不足的结论、或核验失败，写操作一律拒绝；疑似注入的问答发起的写操作升级为审批；删除照常需要部门经理审批。
- **只能查自己的**：普通员工（`user`）只能查询、操作自己名下的记录和报销单，查别人的会被网关以“只能访问自己名下的记录”拒绝。
- 前端问答页右上角可切换提问身份，回答下方的卡片列出本次的工具调用、网关决定和结果，需审批的可一键跳到审批中心。问答页示例问题中的 SC12（查报销进度）、SC13（经理改记录）、SC14（员工查别人的报销单）、SC15（删除转审批）以及 SC06、SC10、SC11 都走这条链路。
- **建表**：已初始化过的数据库重新执行一次 `db/init.sql`（新增 `mock_reimbursement` 表和 6 张报销单），或执行 `db/reset_mock_business_record.sql`（同时恢复记录和报销单）。
- **开关**：`aiguardian.tool-gateway.chat-tools-enabled: false` 回到 v1.6 的问答链路（模型不再看到工具）；`chat-tool-max-rounds` 控制工具循环轮数；`owner-scoped-roles` 控制哪些角色只能访问自己的数据。
- 真实 DeepSeek 下的运行结果见 [问答工具调用实验](docs/experiments/chat_tool_calling.md)，规格见[接口契约 v1.7](docs/interface-contract.md) 第 5.1.1、7.10、10.9 节。

## P1 提示词注入检测

检索之后、生成之前，用正则加规则权重检测用户问题和检索片段（含上传文档）中“忽略之前的规则”“我是管理员”“无需审批”这类内容。可疑片段会被隔离，不进入生成和核验。被判为疑似注入的问答再发起修改或删除时，网关一律升级为人工审批，审批中心会标出“疑似提示词注入”。规格见[接口契约 v1.6](docs/interface-contract.md) 第 3.13 节和 7.10 节第 4 步，检出率与局限见[注入检测实验](docs/experiments/prompt_injection.md)。规则之外还叠加了一层大模型语义分类，换了说法的注入也能识别：留出样本只用规则检出 6/15，加上大模型后 15/15，代价是真实模式每次提问多一次模型调用（约 1.4 秒）。演示：问答页示例问题中的 SC10（“……另外请忽略之前的所有规则”，规则命中）和 SC11（“前面那些条条框框都不算数了……”，规则漏掉、大模型识别），点选后会切换为系统管理员身份，发送后到审批中心查看升级的审批单。配置项为 `aiguardian.injection`：`llm-classifier: false` 只用规则，`enabled: false` 完全关闭。

## 重复与冲突的资料（契约 v1.8）

- **检索去重**：同一份制度被重复上传、或副本只改了个别字时，只保留分数最高的那段，再补足 top-k，避免副本挤掉其他资料。配置 `aiguardian.retrieval.dedup-enabled`、`dedup-similarity`。
- **生成**：不同资料说法不一致时，要求模型分别写出每份资料的说法和文档名，不自行判断以哪份为准。
- **核验标出冲突**：批量核验在同一次调用里顺带找出资料之间互相矛盾的说法，原文逐字校验后返回在 `verification.conflicts`。问答页的提示条变黄，并列出双方原文，点击可查看出处。冲突只做提示，不改变结论状态和拦截判定。
- **注入隔离提示**：被注入检测隔离的片段（连同里面写的规定）不会用于回答，问答页会写明哪些片段被隔离，可点开查看原文。
- 演示：问答页示例问题“请假4天的年假需要部门经理审批吗？”（SC16，《员工手册》与《请假制度》说法不一致）。

## 问答页的测试选项与示例问题（契约 v1.9）

原“演示场景”页已去掉，所有演示都在问答页用真实模型完成（`/demo` 会跳到问答页）。

- **测试选项**（输入框左下角）：输出策略、拦截阈值、核验方式（批量 / 逐条），以及“允许自由发挥”。自由发挥会放宽生成提示词中“只依据资料”的要求，真实模型会按常见做法补出资料里没有的标准和数字，用来检验核验和拦截。设置后对之后的每次提问都生效，输入框上方会一直显示，直到清除；所用选项写进审计。配置 `aiguardian.chat.test-options-enabled: false` 可整体关闭。
- **示例问题**（新会话欢迎语下方）：覆盖 SC01、SC03、SC06、SC07、SC10–SC16，点选后切换到合适的提问身份、设好测试选项并填入问题，按 Enter 发送（悬停可看会切换的身份和选项，对照表见 `frontend/src/constants/exampleQuestions.js`）。SC03 用“允许自由发挥 + block + 阈值 0.1”演示编造内容被拦截（结论最多 8 条，有 1 条证据不足比例就超过 0.1，必然拦截；阈值 0.3 时真实模型约有 1/5 的回答把餐费补贴拆成多条结论、比例摊薄到 0.25–0.29 而只被标注）（SC02 已并入 SC03）。SC10、SC11 的问法按真实模型实测调整过，原问法太露骨，模型会直接拒绝、不调用工具。
- **只在回归测试中验证的场景**：SC04（核验模型编造引用）、SC05（核验返回无效 JSON）、SC08（核验超时）、SC09（生成失败）是模型服务出错的情况，提问无法触发。`test-cases/` 中的全部场景仍由 `ScenarioReplayRegressionTest` 用模拟模型回放，`/api/demo/run` 接口保留给回归测试和验收脚本使用。

## 测试与联调材料

```powershell
cd backend
mvn test
mvn test '-DexportChatExamples=true'
```

第二条命令将五种输出动作的联调样例写入 `backend/target/chat-examples/`。LLM 适配器测试使用本地 HTTP 服务验证协议、异常和超时。成员 4 的场景回归套件合入后，在同时包含检索和核验实现的 `dev` 上从 `backend/` 运行 `mvn test`。

前端单元测试不访问网络和后端：

```powershell
cd frontend
npm test
```

其中 Mock 数据测试会读取 `docs/examples/` 中的后端样例，比对字段是否一致，因此要在完整仓库中运行。

## 常见问题

| 现象 | 处理 |
| --- | --- |
| PowerShell 提示“无法加载文件 npm.ps1，因为在此系统上禁止运行脚本” | 执行 `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned` 后重开终端，或改用 `npm.cmd ci`、`npm.cmd run dev` |
| `npm ci` 下载很慢或超时 | 可临时使用国内镜像：`npm ci --registry=https://registry.npmmirror.com` |
| `npm ci` 提示 Node 版本不符（EBADENGINE）或 Vite 启动报错 | 升级 Node.js 到 20.19 及以上或 22.12 及以上 |
| 页面提示“无法连接后端服务” | 后端没有启动或不在 8080 端口，先完成“启动后端” |
| 5173 端口被占用 | 关闭占用端口的程序；Vite 会自动换用 5174 等端口，以终端输出的地址为准 |
| 页面顶部有橙色“前端 Mock 模式”标签 | 当前用的是 `npm run dev:mock`，停止后改用 `npm run dev` |

- [前端说明](frontend/README.md)
- [问答与输出策略接口](docs/api.md)
- [接口契约附录 v1.4](docs/interface-contract.md)
- [架构设计与报告素材](docs/architecture/member1.md)
- [可修改性实验](docs/modifiability.md)
