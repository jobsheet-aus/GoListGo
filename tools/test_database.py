"""Run GoListGo SQL migrations and regression tests on a disposable local cluster."""
from pathlib import Path
import subprocess
import uuid
import os

ROOT = Path(__file__).resolve().parent.parent
HOST, PORT = '127.0.0.1', '55432'
DB = 'golistgo_test_' + uuid.uuid4().hex
ENV = {k:v for k,v in os.environ.items() if not k.upper().startswith('PG')}

def sql(db, *, query=None, file=None, capture=False):
    args = ['psql', '-X', '-w', '-h', HOST, '-p', PORT, '-U', 'postgres', '-d', db, '-v', 'ON_ERROR_STOP=1']
    if capture: args += ['-Atq']
    args += ['-c', query] if query is not None else ['--single-transaction', '-f', str(file)]
    return subprocess.run(args, env=ENV, check=True, text=True, stdout=subprocess.PIPE if capture else None).stdout

BOOTSTRAP = '''
DO $$ BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='anon') THEN CREATE ROLE anon NOLOGIN; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='authenticated') THEN CREATE ROLE authenticated NOLOGIN; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='service_role') THEN CREATE ROLE service_role NOLOGIN BYPASSRLS; END IF;
END $$;
CREATE SCHEMA auth;
CREATE TABLE auth.users (id uuid PRIMARY KEY, email text, email_confirmed_at timestamptz, confirmed_at timestamptz, last_sign_in_at timestamptz, created_at timestamptz DEFAULT now(), updated_at timestamptz DEFAULT now(), raw_user_meta_data jsonb, raw_app_meta_data jsonb);
CREATE FUNCTION auth.jwt() RETURNS jsonb LANGUAGE sql STABLE AS $$ SELECT coalesce(nullif(current_setting('request.jwt.claims', true), '')::jsonb, '{}'::jsonb) $$;
CREATE FUNCTION auth.uid() RETURNS uuid LANGUAGE sql STABLE AS $$ SELECT nullif(auth.jwt()->>'sub','')::uuid $$;
GRANT USAGE ON SCHEMA auth TO anon, authenticated, service_role;
CREATE SCHEMA realtime;
CREATE TABLE realtime.messages (payload jsonb, event text, topic text, private boolean, extension text DEFAULT 'broadcast');
ALTER TABLE realtime.messages ENABLE ROW LEVEL SECURITY;
CREATE FUNCTION realtime.topic() RETURNS text LANGUAGE sql STABLE AS $$ SELECT current_setting('realtime.topic', true) $$;
CREATE FUNCTION realtime.send(payload jsonb, event text, topic text, private boolean) RETURNS void LANGUAGE sql AS $$ INSERT INTO realtime.messages(payload,event,topic,private) VALUES ($1,$2,$3,$4) $$;
GRANT USAGE ON SCHEMA realtime TO anon, authenticated, service_role;
'''

def main():
    # Never run against the ordinary development server or an arbitrary PG target.
    path = sql('postgres', query='SHOW data_directory', capture=True).strip()
    if Path(path).resolve() != Path('D:/GoListGo_PostgresTest').resolve():
        raise RuntimeError(f'Unexpected test cluster: {path}')
    migrations = sorted((ROOT/'supabase/migrations').glob('*.sql'))
    tests = sorted((ROOT/'supabase/tests').glob('*.sql'))
    if not migrations or not tests: raise RuntimeError('Migrations and SQL tests are required')
    sql('postgres', query=f'CREATE DATABASE {DB}')
    try:
        sql(DB, query=BOOTSTRAP)
        for file in migrations + tests:
            print(f'Running {file.name}', flush=True)
            sql(DB, file=file)
        print('PASS: database migrations and regression tests')
    finally:
        sql('postgres', query=f'DROP DATABASE {DB}')

if __name__ == '__main__': main()
