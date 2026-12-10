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

ALTER TABLE auth.users
    ADD COLUMN IF NOT EXISTS deleted_at timestamptz,
    ADD COLUMN IF NOT EXISTS is_anonymous boolean NOT NULL DEFAULT false;
'''

INVITATION_TEST_HELPER = '''
CREATE FUNCTION jsimplelist.test_create_invitation(
    target_list_id uuid,
    target_email text
)
RETURNS uuid
LANGUAGE sql
SECURITY DEFINER
SET search_path = ''
AS $$
    SELECT jsimplelist_private.create_list_invitation(
        auth.uid(),
        target_list_id,
        target_email
    );
$$;

REVOKE ALL
ON FUNCTION jsimplelist.test_create_invitation(uuid, text)
FROM public, anon, authenticated, service_role;

GRANT EXECUTE
ON FUNCTION jsimplelist.test_create_invitation(uuid, text)
TO authenticated;
'''


def test_concurrent_conversion():
    """Prove the second conversion waits for the first and cannot overwrite it."""
    import time
    import json
    from concurrent.futures import ThreadPoolExecutor

    owner, list_id, item, client = (str(uuid.uuid4()) for _ in range(4))
    sql(DB, query=f"INSERT INTO auth.users(id,email) VALUES ('{owner}','{owner}@example.invalid')")
    identity = f"SET ROLE authenticated; SET request.jwt.claims = '{{\"sub\":\"{owner}\"}}';"
    payload = json.dumps([dict(id=item, description='Original', quantity=2,
        completed=False, position=10, created_at='2026-01-01T00:00:00Z',
        updated_at='2026-01-01T00:00:00Z')])
    def request(name, items):
        return (f"SELECT jsimplelist.create_online_list_atomic('{list_id}',"
            f"'{name}','TODO',10,now(),now(),'{items}'::jsonb,'{client}');")
    args = ['psql','-X','-w','-h',HOST,'-p',PORT,'-U','postgres','-d',DB,
            '-v','ON_ERROR_STOP=1','-Atq']
    tag = 'conversion_' + uuid.uuid4().hex
    first = subprocess.Popen(args, env=ENV, stdin=subprocess.PIPE,
        stdout=subprocess.PIPE, text=True, bufsize=1)
    try:
        first.stdin.write(identity + '\nBEGIN;\n' + request('Original', payload) + '\n')
        first.stdin.flush()
        # Bound the wait for the first response using a worker thread.
        with ThreadPoolExecutor(max_workers=2) as pool:
            line = pool.submit(first.stdout.readline)
            try:
                original = json.loads(line.result(timeout=20))
                if original.get('conversion_created') is not True:
                    raise RuntimeError('First conversion did not create list')
                second_query = (f"SET application_name = '{tag}'; " + identity
                    + request('Replacement', '[]'))
                second = pool.submit(subprocess.run, args + ['-c',second_query],
                    env=ENV, check=True, text=True, capture_output=True, timeout=35)
                deadline = time.monotonic() + 15
                while time.monotonic() < deadline:
                    if second.done():
                        raise RuntimeError('Second conversion did not wait for first transaction')
                    waiting = sql(DB, query=f"SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE application_name='{tag}' AND wait_event_type='Lock')", capture=True).strip()
                    if waiting == 't':
                        break
                    time.sleep(0.1)
                else:
                    raise RuntimeError('Second conversion never reached lock wait')
                first.stdin.write('COMMIT;\n\\q\n')
                first.stdin.flush()
                first.wait(timeout=10)
                if first.returncode:
                    raise RuntimeError('First conversion transaction failed')
                retry = json.loads(second.result(timeout=20).stdout)
                if (retry.get('conversion_created') is not False
                    or retry['list']['name'] != 'Original'
                    or [(i['id'], i['description'], i['quantity']) for i in retry['items']]
                        != [(item, 'Original', 2)]):
                    raise RuntimeError('Concurrent retry modified original list')
                print('PASS: concurrent conversion', flush=True)
            finally:
                if first.poll() is None:
                    first.kill()
                    first.wait()
    finally:
        if first.poll() is None:
            first.kill()
            first.wait()
        first.stdin.close()
        first.stdout.close()

def test_concurrent_revocation():
    """Exercise both orderings of an actual invitation row lock race."""
    import json
    import time
    from concurrent.futures import ThreadPoolExecutor

    args = ['psql', '-X', '-w', '-h', HOST, '-p', PORT, '-U', 'postgres',
            '-d', DB, '-v', 'ON_ERROR_STOP=1', '-Atq']
    for operation, revocation_first in (
        ('cancel', True),
        ('cancel', False),
        ('block', True),
        ('block', False),
        ('send', True),
        ('send', False),
    ):
        owner, member, list_id, client = (str(uuid.uuid4()) for _ in range(4))
        def identity(user):
            claims = json.dumps({'sub': user, 'email': user+'@example.invalid'})
            return f"SET ROLE authenticated; SET request.jwt.claims = '{claims}';"
        sql(DB, query=f"INSERT INTO auth.users(id,email,email_confirmed_at) VALUES ('{owner}','{owner}@example.invalid',now()),('{member}','{member}@example.invalid',now())")
        sql(DB, query=identity(owner)+f"SELECT jsimplelist.create_online_list_atomic('{list_id}','Race','TODO',0,now(),now(),'[]'::jsonb,'{client}');")
        invitation = sql(DB, query=identity(owner)+f"SELECT jsimplelist.test_create_invitation('{list_id}','{member}@example.invalid');", capture=True).strip()
        uuid.UUID(invitation)
        cancel = f"SELECT jsimplelist.cancel_list_invitation('{list_id}','{invitation}');"
        accept = f"SELECT jsimplelist.accept_list_invitation('{invitation}');"
        revoke = (
            cancel if operation == 'cancel'
            else f"SELECT jsimplelist.block_invitation_sender('{invitation}');"
        )
        revoking_user = owner if operation == 'cancel' else member

        first_user, second_user = (
            (revoking_user, member) if revocation_first
            else (member, revoking_user)
        )
        first_sql, second_sql = (
            (revoke, accept) if revocation_first
            else (accept, revoke)
        )
        expected_error = (
            'Invitation not found or no longer active'
            if revocation_first
            else 'Invitation no longer pending'
            if operation == 'cancel'
            else None
        )
        if operation == 'send':
            other_list = str(uuid.uuid4())

            sql(DB, query=identity(owner)+f"SELECT jsimplelist.create_online_list_atomic('{other_list}','Second list','TODO',1,now(),now(),'[]'::jsonb,'{client}');")

            send = (
                "SET LOCAL ROLE service_role; "
                "SELECT jsimplelist.prepare_list_invitation("
                f"'{owner}','{other_list}','{member}@example.invalid');"
            )

            first_user, second_user = (
                (member, owner) if revocation_first else (owner, member)
            )
            first_sql, second_sql = (
                (revoke, send) if revocation_first else (send, revoke)
            )
            expected_error = (
                'Invitation cannot be sent' if revocation_first else None
            )

        tag = 'revocation_' + uuid.uuid4().hex
        first = subprocess.Popen(args, env=ENV, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
        try:
            first.stdin.write(identity(first_user)+'\nBEGIN;\n'+first_sql+"\nSELECT 'ready';\n")
            first.stdin.flush()
            with ThreadPoolExecutor(max_workers=2) as pool:
                def ready():
                    for line in first.stdout:
                        if line.strip() == 'ready': return True
                    return False
                try:
                    if not pool.submit(ready).result(timeout=20):
                        raise RuntimeError('First revocation transaction failed')
                    second = pool.submit(subprocess.run, args+['-c',f"SET application_name = '{tag}'; "+identity(second_user)+second_sql], env=ENV, text=True, capture_output=True, timeout=35)
                    deadline = time.monotonic()+15
                    while time.monotonic() < deadline:
                        if second.done(): raise RuntimeError('Competing invitation operation did not wait')
                        waiting = sql(DB, query=f"SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE application_name='{tag}' AND wait_event_type='Lock')", capture=True).strip()
                        if waiting == 't': break
                        time.sleep(0.1)
                    else:
                        raise RuntimeError('Competing invitation operation never reached lock wait')
                    first.stdin.write('COMMIT;\n\\q\n')
                    first.stdin.flush()
                    first.wait(timeout=10)
                    if first.returncode: raise RuntimeError('First invitation operation failed to commit')
                    result = second.result(timeout=20)
                    if expected_error is None:
                        if result.returncode != 0:
                            raise RuntimeError(
                                f'Competing operation failed: {result.stderr}'
                            )
                    elif result.returncode == 0 or expected_error not in result.stderr:
                        raise RuntimeError(
                            f'Unexpected competing operation result: {result.stderr}'
                        )
                    state = sql(DB, query=f"SELECT (accepted_at IS NOT NULL)::int, (cancelled_at IS NOT NULL)::int, (EXISTS(SELECT 1 FROM jsimplelist.list_members WHERE list_id='{list_id}' AND user_id='{member}' AND removed_at IS NULL))::int FROM jsimplelist.list_invitations WHERE id='{invitation}'", capture=True).strip()
                    expected = (
                        '0|1|0' if revocation_first or operation == 'send'
                        else '1|0|1'
                    )
                    if state != expected:
                        raise RuntimeError(
                            f'Inconsistent invitation race outcome: {state}'
                        )

                    blocked = sql(
                        DB,
                        query=(
                            "SELECT EXISTS (SELECT 1 FROM "
                            "jsimplelist_private.invitation_blocks "
                            f"WHERE recipient_id='{member}' "
                            f"AND sender_id='{owner}')"
                        ),
                        capture=True,
                    ).strip()

                    if blocked != ('t' if operation in ('block', 'send') else 'f'):
                        raise RuntimeError(
                            'Inconsistent sender blocking outcome'
                        )

                    if operation == 'send':
                        sending_state = sql(
                            DB,
                            query=(
                                "SELECT count(*), count(*) FILTER "
                                "(WHERE cancelled_at IS NULL), "
                                "(SELECT count(*) FROM "
                                "jsimplelist_private.invitation_send_attempts "
                                f"WHERE sender_id='{owner}') "
                                "FROM jsimplelist.list_invitations "
                                f"WHERE list_id='{other_list}' "
                                f"AND invited_by='{owner}'"
                            ),
                            capture=True,
                        ).strip()

                        expected_sending = (
                            '0|0|0' if revocation_first else '1|0|1'
                        )

                        if sending_state != expected_sending:
                            raise RuntimeError(
                                f'Inconsistent sending and blocking outcome: {sending_state}'
                            )

                        ordering = (
                            'blocking first' if revocation_first
                            else 'sending first'
                        )
                    else:
                        ordering = (
                            f'{operation} first' if revocation_first
                            else 'acceptance first'
                        )
                    print(
                        f'PASS: concurrent invitation {operation}: {ordering}',
                        flush=True,
                    )
                finally:
                    if first.poll() is None:
                        first.kill()
                        first.wait()
        finally:
            if first.poll() is None:
                first.kill()
                first.wait()
            first.stdin.close()
            first.stdout.close()


def test_concurrent_invitation_sending():
    """Competing requests across lists must share the sender cooldown."""
    import json
    from threading import Barrier
    from concurrent.futures import ThreadPoolExecutor

    owner, first_list, second_list = (
        str(uuid.uuid4()) for _ in range(3)
    )

    sender_email = owner + '@example.invalid'
    recipient_email = str(uuid.uuid4()) + '@example.invalid'

    sql(DB, query=(
        "INSERT INTO auth.users(id,email,email_confirmed_at) "
        f"VALUES ('{owner}','{sender_email}',now())"
    ))

    claims = json.dumps({
        'sub': owner,
        'email': sender_email,
    })

    for list_id in (first_list, second_list):
        sql(DB, query=(
            "SET ROLE authenticated; "
            f"SET request.jwt.claims = '{claims}'; "
            "SELECT jsimplelist.create_online_list_atomic("
            f"'{list_id}','Invitation race','TODO',0,"
            f"now(),now(),'[]'::jsonb,'{uuid.uuid4()}');"
        ))

    args = [
        'psql', '-X', '-w', '-h', HOST, '-p', PORT,
        '-U', 'postgres', '-d', DB,
        '-v', 'ON_ERROR_STOP=1', '-Atq',
    ]

    barrier = Barrier(2)

    def request(list_id):
        barrier.wait(timeout=10)

        query = (
            "SET ROLE service_role; "
            "SELECT jsimplelist.prepare_list_invitation("
            f"'{owner}','{list_id}','{recipient_email}');"
        )

        return subprocess.run(
            args + ['-c', query],
            env=ENV,
            text=True,
            capture_output=True,
            timeout=30,
        )

    with ThreadPoolExecutor(max_workers=2) as pool:
        first = pool.submit(request, first_list)
        second = pool.submit(request, second_list)

        results = [
            first.result(timeout=35),
            second.result(timeout=35),
        ]

    successful = [r for r in results if r.returncode == 0]
    rejected = [r for r in results if r.returncode != 0]

    if len(successful) != 1 or len(rejected) != 1:
        raise RuntimeError(
            'Concurrent invitation requests did not produce '
            f'exactly one authorisation: {results}'
        )

    if (
        'Please wait before inviting this recipient again'
        not in rejected[0].stderr
    ):
        raise RuntimeError(
            'Unexpected concurrent invitation rejection: '
            + rejected[0].stderr
        )

    result = json.loads(successful[0].stdout)

    uuid.UUID(result['invitation_id'])

    state = sql(
        DB,
        query=(
            "SELECT "
            "(SELECT count(*) FROM "
            "jsimplelist_private.invitation_send_attempts "
            f"WHERE sender_id='{owner}'), "
            "(SELECT count(*) FROM jsimplelist.list_invitations "
            f"WHERE invited_by='{owner}' "
            f"AND invited_email='{recipient_email}')"
        ),
        capture=True,
    ).strip()

    if state != '1|1':
        raise RuntimeError(
            f'Concurrent invitation state inconsistent: {state}'
        )

    print('PASS: concurrent invitation sending', flush=True)


def test_concurrent_personal_order():
    """Only one competing rearrangement may apply to the original order."""
    import json
    from threading import Barrier
    from concurrent.futures import ThreadPoolExecutor

    owner = str(uuid.uuid4())
    lists = [str(uuid.uuid4()) for _ in range(3)]

    sql(DB, query=(
        "INSERT INTO auth.users(id,email,email_confirmed_at) "
        f"VALUES ('{owner}','{owner}@example.invalid',now())"
    ))

    claims = json.dumps({'sub': owner})
    identity = (
        "SET ROLE authenticated; "
        f"SET request.jwt.claims = '{claims}'; "
    )

    for index, list_id in enumerate(lists):
        sql(DB, query=identity + (
            "SELECT jsimplelist.create_online_list_atomic("
            f"'{list_id}','Ordering race','TODO',{index * 10},"
            f"now(),now(),'[]'::jsonb,'{uuid.uuid4()}');"
        ))

    def array_sql(ids):
        return "ARRAY[" + ",".join(f"'{i}'" for i in ids) + "]::uuid[]"

    desired_orders = [
        [lists[2], lists[0], lists[1]],
        [lists[1], lists[2], lists[0]],
    ]

    barrier = Barrier(2)

    def request(desired):
        barrier.wait(timeout=10)

        result = sql(DB, query=identity + (
            "SELECT jsimplelist.reorder_my_online_lists("
            f"{array_sql(lists)},{array_sql(desired)});"
        ), capture=True)

        return json.loads(result.strip())

    with ThreadPoolExecutor(max_workers=2) as pool:
        first = pool.submit(request, desired_orders[0])
        second = pool.submit(request, desired_orders[1])

        results = [
            first.result(timeout=30),
            second.result(timeout=30),
        ]

    statuses = sorted(result.get('status') for result in results)

    if statuses != ['applied', 'conflict']:
        raise RuntimeError(
            f'Unexpected concurrent reorder results: {results}'
        )

    winner = next(
        index for index, result in enumerate(results)
        if result['status'] == 'applied'
    )

    saved = json.loads(sql(
        DB,
        query=identity + "SELECT jsimplelist.get_my_online_lists();",
        capture=True,
    ).strip())

    if [entry['id'] for entry in saved] != desired_orders[winner]:
        raise RuntimeError('Concurrent reorder corrupted saved ordering')

    print('PASS: concurrent personal list ordering', flush=True)


def test_concurrent_support_submission():
    """Concurrent enquiries must respect the same account-wide limit."""
    import json
    from threading import Barrier
    from concurrent.futures import ThreadPoolExecutor

    owner = str(uuid.uuid4())

    sql(DB, query=(
        "INSERT INTO auth.users(id,email,email_confirmed_at) "
        f"VALUES ('{owner}','{owner}@example.invalid',now())"
    ))

    claims = json.dumps({'sub': owner})
    identity = (
        "SET ROLE authenticated; "
        f"SET request.jwt.claims = '{claims}'; "
    )

    # Establish the database-defined limit without hardcoding its value.
    args = [
        'psql', '-X', '-w', '-h', HOST, '-p', PORT,
        '-U', 'postgres', '-d', DB,
        '-v', 'ON_ERROR_STOP=1', '-Atq',
    ]

    accepted = []

    for _ in range(100):
        result = subprocess.run(
            args + ['-c', identity + (
                "SELECT jsimplelist.create_support_thread("
                "'Rate limit fixture','Initial message');"
            )],
            env=ENV,
            text=True,
            capture_output=True,
            timeout=30,
        )

        if result.returncode != 0:
            if 'Daily new enquiry limit reached' not in result.stderr:
                raise RuntimeError(result.stderr)
            break

        accepted.append(str(uuid.UUID(result.stdout.strip())))
    else:
        raise RuntimeError('No effective new enquiry limit detected')

    if not accepted:
        raise RuntimeError('Support enquiry creation failed')

    # Age one enquiry beyond the rolling window, leaving one slot.
    sql(DB, query=(
        "UPDATE jsimplelist_private.support_threads "
        "SET created_at = clock_timestamp() - interval '25 hours' "
        f"WHERE id = '{accepted[0]}'"
    ))

    barrier = Barrier(2)

    def request():
        barrier.wait(timeout=10)

        return subprocess.run(
            args + ['-c', identity + (
                "SELECT jsimplelist.create_support_thread("
                "'Concurrent enquiry','Concurrent message');"
            )],
            env=ENV,
            text=True,
            capture_output=True,
            timeout=30,
        )

    with ThreadPoolExecutor(max_workers=2) as pool:
        first = pool.submit(request)
        second = pool.submit(request)

        results = [
            first.result(timeout=35),
            second.result(timeout=35),
        ]

    successful = [r for r in results if r.returncode == 0]
    rejected = [r for r in results if r.returncode != 0]

    if len(successful) != 1 or len(rejected) != 1:
        raise RuntimeError(
            f'Concurrent support submission limit failed: {results}'
        )

    if 'Daily new enquiry limit reached' not in rejected[0].stderr:
        raise RuntimeError(
            'Unexpected support submission rejection: '
            + rejected[0].stderr
        )

    uuid.UUID(successful[0].stdout.strip())

    saved = int(sql(
        DB,
        query=(
            "SELECT count(*) "
            "FROM jsimplelist_private.support_threads "
            f"WHERE owner_id = '{owner}' "
            "AND created_at > clock_timestamp() - interval '24 hours'"
        ),
        capture=True,
    ).strip())

    if saved != len(accepted):
        raise RuntimeError(
            'Concurrent submissions exceeded the enquiry limit'
        )

    print('PASS: concurrent support submission', flush=True)




def test_concurrent_support_email_claims():
    """Competing email workers must not claim the same job."""
    import json
    from threading import Barrier
    from concurrent.futures import ThreadPoolExecutor

    owner, staff = (str(uuid.uuid4()) for _ in range(2))

    sql(DB, query=(
        "INSERT INTO auth.users(id,email,email_confirmed_at) VALUES "
        f"('{owner}','{owner}@example.invalid',now()),"
        f"('{staff}','{staff}@example.invalid',now()); "
        "INSERT INTO jsimplelist_private.support_staff(user_id) "
        f"VALUES ('{staff}');"
    ))

    try:
        claims = json.dumps({'sub': owner})

        thread_id = sql(DB, query=(
            "SET ROLE authenticated; "
            f"SET request.jwt.claims = '{claims}'; "
            "SELECT jsimplelist.create_support_thread("
            "'Concurrent delivery test','Initial message');"
        ), capture=True).strip()

        uuid.UUID(thread_id)

        expected = json.loads(sql(DB, query=(
            "SELECT coalesce(jsonb_agg(o.id), '[]'::jsonb) "
            "FROM jsimplelist_private.support_email_outbox o "
            "JOIN jsimplelist_private.support_messages m "
            "ON m.id = o.message_id "
            f"WHERE m.thread_id = '{thread_id}';"
        ), capture=True).strip())

        if not expected:
            raise RuntimeError('Support email fixture was not queued')

        barrier = Barrier(2)

        def claim():
            barrier.wait(timeout=10)

            result = sql(DB, query=(
                "SET ROLE service_role; "
                "SELECT coalesce(jsonb_agg(j), '[]'::jsonb) "
                "FROM jsimplelist.claim_support_email_jobs() j;"
            ), capture=True)

            return json.loads(result.strip())

        with ThreadPoolExecutor(max_workers=2) as pool:
            first = pool.submit(claim)
            second = pool.submit(claim)

            results = [
                first.result(timeout=30),
                second.result(timeout=30),
            ]

        claimed = [
            job['job_id']
            for batch in results
            for job in batch
        ]

        if len(claimed) != len(set(claimed)):
            raise RuntimeError(
                'Concurrent workers claimed duplicate email jobs'
            )

        if not set(expected).issubset(claimed):
            raise RuntimeError(
                'Concurrent workers failed to claim expected jobs'
            )

        for batch in results:
            for job in batch:
                job_id = str(uuid.UUID(job['job_id']))
                token = str(uuid.UUID(job['delivery_token']))

                result = sql(DB, query=(
                    "SET ROLE service_role; "
                    "SELECT jsimplelist.finish_support_email_job("
                    f"'{job_id}','{token}',true);"
                ), capture=True).strip()

                if result != 't':
                    raise RuntimeError(
                        'Valid concurrent claim could not be completed'
                    )

        print('PASS: concurrent support email claims', flush=True)

    finally:
        sql(DB, query=(
            "DELETE FROM auth.users "
            f"WHERE id IN ('{owner}','{staff}');"
        ))


def test_concurrent_support_retries():
    """Concurrent identical requests must produce one submission."""
    import json
    from threading import Barrier
    from concurrent.futures import ThreadPoolExecutor

    owner, staff, enquiry, reply = (
        str(uuid.uuid4()) for _ in range(4)
    )

    sql(DB, query=(
        "INSERT INTO auth.users(id,email,email_confirmed_at) VALUES "
        f"('{owner}','{owner}@example.invalid',now()),"
        f"('{staff}','{staff}@example.invalid',now()); "
        "INSERT INTO jsimplelist_private.support_staff(user_id) "
        f"VALUES ('{staff}');"
    ))

    try:
        claims = json.dumps({'sub': owner})

        def race(statement, expected):
            barrier = Barrier(2)

            def submit():
                barrier.wait(timeout=10)

                return sql(DB, query=(
                    "SET ROLE authenticated; "
                    f"SET request.jwt.claims = '{claims}'; "
                    f"{statement}"
                ), capture=True).strip()

            with ThreadPoolExecutor(max_workers=2) as pool:
                first = pool.submit(submit)
                second = pool.submit(submit)

                results = [
                    first.result(timeout=30),
                    second.result(timeout=30),
                ]

            if any(result != expected for result in results):
                raise RuntimeError(
                    'Concurrent support retry returned incorrect identifier'
                )

        race(
            "SELECT jsimplelist.create_support_thread("
            "'Concurrent retry','Initial message',"
            f"'{enquiry}');",
            enquiry,
        )

        race(
            "SELECT jsimplelist.send_support_message("
            f"'{enquiry}','Follow-up message',false,'{reply}');",
            reply,
        )

        result = json.loads(sql(DB, query=(
            "SELECT jsonb_build_object("
            "'threads', ("
            "SELECT count(*) "
            "FROM jsimplelist_private.support_threads "
            f"WHERE owner_id = '{owner}'"
            "), "
            "'messages', ("
            "SELECT count(*) "
            "FROM jsimplelist_private.support_messages "
            f"WHERE thread_id = '{enquiry}'"
            "), "
            "'notifications', ("
            "SELECT count(*) "
            "FROM jsimplelist_private.support_email_outbox o "
            "JOIN jsimplelist_private.support_messages m "
            "ON m.id = o.message_id "
            f"WHERE m.thread_id = '{enquiry}' "
            f"AND o.recipient_id = '{staff}'"
            "));"
        ), capture=True).strip())

        expected = {
            'threads': 1,
            'messages': 2,
            'notifications': 2,
        }

        if result != expected:
            raise RuntimeError(
                f'Concurrent support retries duplicated submissions: {result}'
            )

        print('PASS: concurrent support retries', flush=True)

    finally:
        sql(DB, query=(
            "DELETE FROM auth.users "
            f"WHERE id IN ('{owner}','{staff}');"
        ))



def test_concurrent_notifications():
    """Verify notification submission and delivery under concurrency."""
    import json
    from threading import Barrier
    from concurrent.futures import ThreadPoolExecutor

    args = [
        'psql', '-X', '-w', '-h', HOST, '-p', PORT,
        '-U', 'postgres', '-d', DB,
        '-v', 'ON_ERROR_STOP=1', '-Atq',
    ]

    owner, member = (str(uuid.uuid4()) for _ in range(2))

    def identity(user):
        claims = json.dumps({
            'sub': user,
            'email': user + '@example.invalid',
        })

        return (
            "SET ROLE authenticated; "
            f"SET request.jwt.claims = '{claims}'; "
        )

    def race(statements):
        barrier = Barrier(len(statements))

        def execute(statement):
            barrier.wait(timeout=10)

            return subprocess.run(
                args + ['-c', statement],
                env=ENV,
                text=True,
                capture_output=True,
                timeout=30,
            )

        with ThreadPoolExecutor(
            max_workers=len(statements)
        ) as pool:
            futures = [
                pool.submit(execute, statement)
                for statement in statements
            ]

            return [
                future.result(timeout=35)
                for future in futures
            ]

    def create_shared_list():
        list_id = str(uuid.uuid4())

        sql(DB, query=identity(owner) + (
            "SELECT jsimplelist.create_online_list_atomic("
            f"'{list_id}','Notification race','TODO',0,"
            f"now(),now(),'[]'::jsonb,'{uuid.uuid4()}');"
        ))

        invitation = sql(
            DB,
            query=identity(owner) + (
                "SELECT jsimplelist.test_create_invitation("
                f"'{list_id}','{member}@example.invalid');"
            ),
            capture=True,
        ).strip()

        uuid.UUID(invitation)

        sql(DB, query=identity(member) + (
            "SELECT jsimplelist.accept_list_invitation("
            f"'{invitation}');"
        ))

        return list_id

    def request(list_id, request_id):
        return identity(owner) + (
            "SELECT jsimplelist.notify_list_members("
            f"'{owner}','{list_id}','{request_id}');"
        )

    def queued_jobs(list_id):
        return json.loads(sql(
            DB,
            query=(
                "SELECT coalesce(jsonb_agg(id), '[]'::jsonb) "
                "FROM jsimplelist.push_outbox "
                f"WHERE list_id='{list_id}' "
                "AND event_type='list_updated';"
            ),
            capture=True,
        ).strip())

    sql(DB, query=(
        "INSERT INTO auth.users(id,email,email_confirmed_at) VALUES "
        f"('{owner}','{owner}@example.invalid',now()),"
        f"('{member}','{member}@example.invalid',now());"
    ))

    # Fixtures are removed with the disposable database.
    first_list = create_shared_list()
    second_list = create_shared_list()

    # Identical submissions must return the same logical
    # acknowledgement without generating duplicate jobs.

    request_id = str(uuid.uuid4())
    statement = request(first_list, request_id)

    results = race([statement, statement])

    if any(result.returncode for result in results):
        raise RuntimeError(
            f'Concurrent identical notification failed: {results}'
        )

    acknowledgements = [
        json.loads(result.stdout.strip())
        for result in results
    ]

    statuses = sorted(
        result['status']
        for result in acknowledgements
    )

    if statuses != ['already_queued', 'queued']:
        raise RuntimeError(
            f'Incorrect notification acknowledgement: {statuses}'
        )

    if any(
        result['recipient_count'] != 1
        for result in acknowledgements
    ):
        raise RuntimeError(
            'Concurrent notification recipient count is incorrect'
        )

    first_jobs = queued_jobs(first_list)

    if len(first_jobs) != 1:
        raise RuntimeError(
            'Concurrent identical submissions duplicated delivery'
        )

    print(
        'PASS: concurrent notification idempotency',
        flush=True,
    )

    # Different request identities must not bypass the
    # database-defined sender/list cooldown.

    results = race([
        request(second_list, str(uuid.uuid4())),
        request(second_list, str(uuid.uuid4())),
    ])

    successful = [
        result for result in results
        if result.returncode == 0
    ]

    rejected = [
        result for result in results
        if result.returncode != 0
    ]

    if len(successful) != 1 or len(rejected) != 1:
        raise RuntimeError(
            f'Concurrent notification cooldown failed: {results}'
        )

    if 'wait' not in rejected[0].stderr.lower():
        raise RuntimeError(
            'Unexpected notification rejection: '
            + rejected[0].stderr
        )

    acknowledgement = json.loads(
        successful[0].stdout.strip()
    )

    if (
        acknowledgement['status'] != 'queued'
        or acknowledgement['recipient_count'] != 1
    ):
        raise RuntimeError(
            'Incorrect concurrent notification acknowledgement'
        )

    second_jobs = queued_jobs(second_list)

    if len(second_jobs) != 1:
        raise RuntimeError(
            'Concurrent distinct submissions duplicated delivery'
        )

    print(
        'PASS: concurrent notification cooldown',
        flush=True,
    )

    # Membership setup also generates invitation notifications.
    # Exclude those fixture jobs from this delivery-specific test.
    # This is privileged fixture preparation in a disposable DB.

    sql(DB, query=(
        "UPDATE jsimplelist.push_outbox "
        "SET cancelled_at=now() "
        f"WHERE list_id IN ('{first_list}','{second_list}') "
        "AND event_type <> 'list_updated' "
        "AND sent_at IS NULL "
        "AND cancelled_at IS NULL;"
    ))

    expected = set(first_jobs + second_jobs)

    claim = (
        "SET ROLE service_role; "
        "SELECT coalesce(jsonb_agg(j), '[]'::jsonb) "
        "FROM jsimplelist.claim_notification_delivery() j;"
    )

    results = race([claim, claim])

    if any(result.returncode for result in results):
        raise RuntimeError(
            f'Concurrent delivery claim failed: {results}'
        )

    jobs = [
        job
        for result in results
        for job in json.loads(result.stdout.strip())
    ]

    ids = [job['id'] for job in jobs]

    if len(ids) != len(set(ids)):
        raise RuntimeError(
            'Competing workers claimed duplicate notifications'
        )

    if set(ids) != expected:
        raise RuntimeError(
            f'Incorrect notification claims: {ids}'
        )

    for job in jobs:
        job_id = str(uuid.UUID(job['id']))
        token = str(uuid.UUID(job['claim_token']))

        result = sql(
            DB,
            query=(
                "SET ROLE service_role; "
                "SELECT jsimplelist.finish_notification_delivery("
                f"'{job_id}','{token}','sent','push',NULL);"
            ),
            capture=True,
        ).strip()

        if result != 't':
            raise RuntimeError(
                'Valid notification claim could not be completed'
            )

    # Completed jobs must not subsequently be reclaimed.

    remaining = json.loads(sql(
        DB,
        query=claim,
        capture=True,
    ).strip())

    if remaining:
        raise RuntimeError(
            'Completed notification jobs remained claimable'
        )

    print(
        'PASS: concurrent notification delivery claims',
        flush=True,
    )



def main():
    # Never run against the ordinary development server or an arbitrary PG target.
    path = sql('postgres', query='SHOW data_directory', capture=True).strip()
    if Path(path).resolve() != Path('D:/GoListGo_PostgresTest').resolve():
        raise RuntimeError(f'Unexpected test cluster: {path}')
    migrations = sorted((ROOT/'supabase/migrations').glob('*.sql'))
    tests = sorted((ROOT/'supabase/tests').glob('*.sql'))
    if not migrations or not tests: raise RuntimeError('Migrations and SQL tests are required')
    if sql(
        'postgres',
        query="SELECT EXISTS (SELECT FROM pg_roles WHERE rolname='analytics_reporter')",
        capture=True,
    ).strip() == 't':
        raise RuntimeError(
            'Reporting role already exists in the test cluster'
        )

    sql('postgres', query=f'CREATE DATABASE {DB}')
    try:
        sql(DB, query=BOOTSTRAP)
        for file in migrations:
            print(f'Running {file.name}', flush=True)
            sql(DB, file=file)

        # Membership fixtures are independent of email delivery limits.
        sql(DB, query=INVITATION_TEST_HELPER)

        # Exercise notification claims before other regression
        # fixtures populate the global delivery queue.
        test_concurrent_notifications()

        for file in tests:
            print(f'Running {file.name}', flush=True)
            sql(DB, file=file)
        test_concurrent_conversion()
        test_concurrent_revocation()
        test_concurrent_invitation_sending()
        test_concurrent_personal_order()
        test_concurrent_support_submission()
        test_concurrent_support_email_claims()
        test_concurrent_support_retries()
        print('PASS: database migrations and regression tests')
    finally:
        sql('postgres', query=f'DROP DATABASE {DB}')
        sql('postgres', query='DROP ROLE IF EXISTS analytics_reporter')

if __name__ == '__main__': main()
