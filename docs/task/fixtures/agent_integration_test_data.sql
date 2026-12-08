-- Agent 集成测试 Fixture
--
-- 本脚本在每次导入时生成三个独立的随机 V2 Token，明文只输出一次，并在一小时后过期。
-- 请仅在受限的本地终端运行，立即将输出写入当前会话的环境变量，不要保存到仓库或日志。
--
-- 导入方式（分别设置可写用户、无回写权限用户和项目）:
--   $env:MS_USER_ID='REPLACE_WITH_LOCAL_USER_ID'
--   $env:MS_READONLY_USER_ID='REPLACE_WITH_READONLY_USER_ID'
--   $env:MS_PROJECT_ID='100001100001'
--   (Get-Content docs/task/fixtures/agent_integration_test_data.sql `
--     -replace 'REPLACE_USER_ID',$env:MS_USER_ID `
--     -replace 'REPLACE_READONLY_USER_ID',$env:MS_READONLY_USER_ID `
--     -replace 'REPLACE_PROJECT_ID',$env:MS_PROJECT_ID) |
--     docker exec -i ms-dev-mysql mysql -uroot -pPassword123@mysql metersphere
--
-- 将一次性输出分别设置为 MS_AGENT_TOKEN、MS_AGENT_TOKEN_READONLY 和 MS_AGENT_TOKEN_AGENT_ALL 后验证:
--   .\scripts\verify-agent-api.ps1 -ProjectId $env:MS_PROJECT_ID
--   .\scripts\verify-agent-conversation-loop.ps1 -Token $env:MS_AGENT_TOKEN_AGENT_ALL -ProjectId $env:MS_PROJECT_ID -SkipProjectCreate

SET @fixture_user_id = 'REPLACE_USER_ID';
SET @fixture_readonly_user_id = 'REPLACE_READONLY_USER_ID';
SET @fixture_project_id = 'REPLACE_PROJECT_ID';
SET @fixture_created_at = UNIX_TIMESTAMP() * 1000;
SET @fixture_expire_at = @fixture_created_at + (60 * 60 * 1000);

-- 使历史版本导入的固定凭证记录失效；应用层也会拒绝这些已泄露的记录 ID。
UPDATE agent_token
SET enable = 0,
    status = 'REVOKED',
    revoked_at = @fixture_created_at,
    revoked_by = @fixture_user_id
WHERE id IN ('agent-token-demo-001', 'agent-token-demo-read', 'agent-token-demo-all');

SET @functional_public_id = LOWER(HEX(RANDOM_BYTES(6)));
SET @functional_secret = LOWER(HEX(RANDOM_BYTES(32)));
SET @functional_token = CONCAT('msat_', @functional_public_id, '_', @functional_secret);

SET @readonly_public_id = LOWER(HEX(RANDOM_BYTES(6)));
SET @readonly_secret = LOWER(HEX(RANDOM_BYTES(32)));
SET @readonly_token = CONCAT('msat_', @readonly_public_id, '_', @readonly_secret);

SET @agent_all_public_id = LOWER(HEX(RANDOM_BYTES(6)));
SET @agent_all_secret = LOWER(HEX(RANDOM_BYTES(32)));
SET @agent_all_token = CONCAT('msat_', @agent_all_public_id, '_', @agent_all_secret);

INSERT INTO agent_token (
    id, name, public_id, token_prefix, token_hash, secret_hash, display_prefix,
    user_id, project_id, project_ids, scopes, client_type, expire_time,
    enable, status, invocation_count, token_version, create_time, create_user
) VALUES (
    CONCAT('agent-fixture-', LOWER(HEX(RANDOM_BYTES(16)))),
    'Local Dev Agent',
    @functional_public_id,
    'msat_',
    SHA2(LOWER(HEX(RANDOM_BYTES(32))), 256),
    SHA2(@functional_secret, 256),
    CONCAT('msat_', @functional_public_id, '_...'),
    @fixture_user_id,
    @fixture_project_id,
    JSON_ARRAY(@fixture_project_id),
    'FUNCTIONAL_ALL',
    'GENERIC',
    @fixture_expire_at,
    1,
    'ACTIVE',
    0,
    2,
    @fixture_created_at,
    @fixture_user_id
), (
    CONCAT('agent-fixture-', LOWER(HEX(RANDOM_BYTES(16)))),
    'Local Dev Agent ReadOnly',
    @readonly_public_id,
    'msat_',
    SHA2(LOWER(HEX(RANDOM_BYTES(32))), 256),
    SHA2(@readonly_secret, 256),
    CONCAT('msat_', @readonly_public_id, '_...'),
    @fixture_readonly_user_id,
    @fixture_project_id,
    JSON_ARRAY(@fixture_project_id),
    'FUNCTIONAL_READ',
    'GENERIC',
    @fixture_expire_at,
    1,
    'ACTIVE',
    0,
    2,
    @fixture_created_at,
    @fixture_user_id
), (
    CONCAT('agent-fixture-', LOWER(HEX(RANDOM_BYTES(16)))),
    'Local Dev Agent ALL',
    @agent_all_public_id,
    'msat_',
    SHA2(LOWER(HEX(RANDOM_BYTES(32))), 256),
    SHA2(@agent_all_secret, 256),
    CONCAT('msat_', @agent_all_public_id, '_...'),
    @fixture_user_id,
    @fixture_project_id,
    JSON_ARRAY(@fixture_project_id),
    'AGENT_ALL',
    'GENERIC',
    @fixture_expire_at,
    1,
    'ACTIVE',
    0,
    2,
    @fixture_created_at,
    @fixture_user_id
);

-- 仅通过当前 mysql 客户端输出一次；数据库只保存不可逆摘要。
SELECT 'MS_AGENT_TOKEN' AS environment_variable,
       @functional_token AS token,
       @fixture_expire_at AS expire_time;
SELECT 'MS_AGENT_TOKEN_READONLY' AS environment_variable,
       @readonly_token AS token,
       @fixture_expire_at AS expire_time;
SELECT 'MS_AGENT_TOKEN_AGENT_ALL' AS environment_variable,
       @agent_all_token AS token,
       @fixture_expire_at AS expire_time;

SET @functional_secret = NULL;
SET @functional_token = NULL;
SET @readonly_secret = NULL;
SET @readonly_token = NULL;
SET @agent_all_secret = NULL;
SET @agent_all_token = NULL;

-- 模块别名示例（CW -> 财务模块，需替换 module_id）
-- INSERT INTO agent_module_alias (id, project_id, alias, module_id, create_time, create_user)
-- VALUES ('alias-cw-001', 'REPLACE_PROJECT_ID', 'CW', 'REPLACE_FINANCE_MODULE_ID', UNIX_TIMESTAMP() * 1000, 'REPLACE_USER_ID');
