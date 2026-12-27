"""在专用容器中新建合成库，模拟迁移中断后重跑；保留测试库。"""
import argparse
from pathlib import Path
import secrets
import subprocess

p=argparse.ArgumentParser(); p.add_argument('--container',required=True); args=p.parse_args()
if args.container != 'campusmember5baseline-db-1':
    raise SystemExit('仅允许本任务隔离 MySQL 容器')
database='campus_m5_resume_'+secrets.token_hex(4)
root=Path(__file__).resolve().parents[1]
migration=(root/'后端/src/main/resources/db/migrations/20261210_member5_order_management.sql').read_text(encoding='utf-8')
marker='CREATE TABLE IF NOT EXISTS campus_group_management_event'
assert migration.count(marker)==1
def mysql(sql):
    result=subprocess.run(['docker','exec','-i',args.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --batch --skip-column-names'],input=sql,text=True,encoding='utf-8',capture_output=True,timeout=60)
    if result.returncode: raise RuntimeError('隔离迁移命令失败：'+result.stderr[:1000])
    return result.stdout.strip()
mysql(f"CREATE DATABASE `{database}` CHARACTER SET utf8mb4; USE `{database}`; CREATE TABLE campus_group_order (id VARCHAR(36) PRIMARY KEY) ENGINE=InnoDB; INSERT INTO campus_group_order VALUES ('synthetic-retained-order');")
mysql(f'USE `{database}`;\n'+migration.split(marker)[0])
partial=mysql(f"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='{database}' AND table_name IN ('campus_group_management','campus_group_publication_confirmation','campus_group_management_event','campus_group_management_idempotency');")
assert partial=='2',partial
mysql(f'USE `{database}`;\n'+migration)
query=f"USE `{database}`; SELECT COUNT(*) FROM campus_group_order WHERE id='synthetic-retained-order'; SELECT COUNT(*) FROM campus_group_management WHERE group_id='synthetic-retained-order'; SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='{database}' AND table_name IN ('campus_group_management','campus_group_publication_confirmation','campus_group_management_event','campus_group_management_idempotency');"
first=mysql(query)
assert first.splitlines()==['1','1','4'],first
mysql(f'USE `{database}`;\n'+migration)
assert mysql(query)==first
print(f'迁移中断后恢复及再次执行通过；保留合成订单与回填；独立测试库 {database} 已保留。')
