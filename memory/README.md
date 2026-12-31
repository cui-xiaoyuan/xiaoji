# 自托管记忆库

单用户参考实现，使用 Python、SQLite、Nginx SCGI 与 systemd 套接字激活。仅本机记事和提醒时无需部署。所有示例域名均为占位符。请在独立测试环境先使用虚构数据。

## 先验证接口

在项目根目录运行 Android 单元测试后，执行下列命令。测试自行建立临时数据库，无需服务器密钥。未生成 Android 样本时，跨端任务测试会跳过。

```bash
cd memory
python3 -B -m unittest discover
python3 -B -c 'import test_voice; test_voice.test_append_and_retry()'
```

## 部署清单

1. 准备 Linux、Python 3.12、SQLite、Nginx、TLS 证书及 systemd。建立无登录权限的 xiaoji 系统用户和组。将 memory.py、gateway.py、mirror.py、phone_notes.py、assistant.py 和 schema.sql 放在 /opt/xiaoji，程序由管理员拥有，服务用户仅可读。
2. 创建 /var/lib/xiaoji，属主为 xiaoji，权限 0700。使用服务用户在该目录运行 `sqlite3 memory.sqlite3 < /opt/xiaoji/schema.sql`。创建 devices 子目录，仅允许管理员写入、服务组读取。不要将数据库或设备凭据放进网站目录。
3. 修改 xiaoji-memory.service 中的 Python 路径，以及 xiaoji-memory.socket 内的 Nginx 用户和组。检查后将两份单元装入 /etc/systemd/system，重载 systemd 并启用 xiaoji-memory.socket。网关从文件描述符 3 接收连接。
4. 在部署副本中把 memory.example.com 换成自己的域名。按 memory.example.com.conf 配置 Nginx，替换证书路径，验证配置后重载。仅通过 HTTPS 暴露 POST /v1/memory，关闭正文和认证头日志。未携带凭据的请求应被拒绝。data-http.conf 与 data-tls.conf 属于分阶段示例，勿与完整配置重复启用。
5. 可选备份使用 backup.py 和对应的 systemd 单元。需要 GnuPG、受保护的 /etc/xiaoji/backup.key 和 /var/backups/xiaoji 目录。示例会检查归档、记录和修订数量，空库可能拒绝备份。证书续期脚本依赖特定服务器面板，请按自己的环境调整。

## 从 3.0 更新服务

先备份数据库和原有程序，一起部署 gateway.py、assistant.py、phone_notes.py、memory.py 和 mirror.py。确认服务账号可读，再重启服务并用测试客户端验证。分类表按需创建。只有本机记事时无需部署服务器。

3.7 的 phone 授权可通过 `assistant_find` 检索可用记录，包括个人资料，通过 `classify_note` 维护笔记标签，通过 `assistant_change` 新增、替换或删除允许的条目。更改请求校验确认字段、记录版本和请求标识。语音确认由客户端完成，持有 phone 凭据的客户端能直接提交请求。升级前请审查已绑定设备，撤销不再信任的授权。mirror 仍仅可分页读取，不能提交变更。

## 设备绑定

- phone 角色负责语音记录、历史与修改，mirror 只允许分页同步，desktop 用于桌面管理。每个角色使用独立凭据。服务端只存相应的 SHA-256 摘要，不要公开这些文件。
- bind_phone.py 依赖 adb run-as，**只能用于自行编译的可调试包**。公开 Release 不能通过这个脚本直接绑定。不要卸载已有数据的正式版来切换调试版。
- 先审阅脚本，设置 client.py 的 HOST 和各脚本 SSH 目标，预先核对 SSH 主机指纹。XJ_CONTROL 指向已认证的 SSH 控制套接字，XJ_SERIAL 指定授权的 USB 设备。打开调试应用一次，确认数据归属，再运行 `python3 bind_phone.py`。需要只读镜像时另外运行 `python3 bind_phone.py --mirror`。工具会拒绝静默替换已有的不同凭据。
- client.py 的 enroll 入口依赖 macOS 钥匙串。verify_phone.py 需要设备上的 curl 及已绑定的 desktop、phone 两端。旧版飞书迁移工具 transfer.py 还依赖使用者提供的索引适配器目录 XJ_IMPORT_ADAPTER（refresh_index 和 records_index）以及 FEISHU_BASE_TOKEN、FEISHU_TABLE_ID。迁移不属于常规安装步骤，仓库不含私人索引或原始资料。
