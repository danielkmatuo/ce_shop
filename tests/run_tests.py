#!/usr/bin/env python3
"""Real-process integration tests for ce_shop. Run from anywhere: python3 tests/run_tests.py."""
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def free_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


def wait_for(predicate, message, timeout=25):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if predicate():
            return
        time.sleep(.1)
    raise AssertionError('Timed out: ' + message)


def open_port(port):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=.3):
            return True
    except OSError:
        return False


class Suite:
    def __init__(self, directory, zk_home):
        self.directory = Path(directory)
        self.build = self.directory / 'classes'
        self.build.mkdir()
        self.cp = os.pathsep.join([str(self.build), str(zk_home / 'lib' / '*')])
        self.zk_cp = os.pathsep.join([str(zk_home / 'lib' / '*'), str(zk_home / 'conf')])
        self.processes = []
        self.logs = []

    def compile(self):
        sources = sorted((ROOT / 'src').rglob('*.java')) + [ROOT / 'tests/IntegrationTests.java']
        subprocess.run(['javac','-cp',self.cp,'-d',str(self.build),*map(str,sources)], check=True, timeout=60, cwd=ROOT)
        print('PASS: application and test compilation', flush=True)

    def spawn(self, name, args):
        log = self.directory / (name + '.log')
        with log.open('w') as out:
            process = subprocess.Popen(args, cwd=ROOT, stdout=out, stderr=subprocess.STDOUT)
        self.processes.append(process)
        self.logs.append(log)
        return process, log

    def stop(self, process, abrupt=False):
        if process.poll() is None:
            if abrupt:
                process.kill()
            else:
                process.terminate()
            try:
                process.wait(timeout=8)
            except subprocess.TimeoutExpired:
                process.kill(); process.wait(timeout=5)

    def cleanup(self):
        for process in reversed(self.processes):
            self.stop(process)

    def show_logs(self):
        for log in self.logs:
            print(f'\n--- {log.name} (last 4000 characters) ---', file=sys.stderr)
            print(log.read_text(errors='replace')[-4000:], file=sys.stderr)

    def zk(self, name):
        runtime = self.directory / name
        runtime.mkdir()
        (runtime / 'data').mkdir()
        port = free_port()
        cfg = runtime / 'zoo.cfg'
        cfg.write_text(f'tickTime=2000\ndataDir={runtime / "data"}\nclientPort={port}\nclientPortAddress=127.0.0.1\nadmin.enableServer=false\n')
        p, log = self.spawn(name, ['java','-cp',self.zk_cp,'org.apache.zookeeper.server.quorum.QuorumPeerMain',str(cfg)])
        def available():
            if p.poll() is not None:
                raise AssertionError(f'{name} exited unexpectedly; see {log}')
            return open_port(port)
        wait_for(available, name + ' listening')
        return p, f'127.0.0.1:{port}'

    def server(self, name, address, port, size=None):
        args = ['java','-cp',self.cp,'-Djava.rmi.server.hostname=127.0.0.1','server.ShopServer',address,str(port)]
        if size is not None:
            args.append(str(size))
        return self.spawn(name,args)

    def wait_log(self, process, log, text):
        def found():
            if process.poll() is not None:
                raise AssertionError(f'{log.name}: server exited before {text}')
            return text in log.read_text(errors='replace')
        wait_for(found, log.name + ': ' + text)

    def test(self, *args, timeout=90):
        result = subprocess.run(['java','-cp',self.cp,'IntegrationTests',*map(str,args)], cwd=ROOT, capture_output=True, text=True, timeout=timeout)
        if result.returncode:
            print(result.stdout, file=sys.stderr); print(result.stderr, file=sys.stderr)
            raise AssertionError('Java test failed: ' + ' '.join(map(str,args)))
        for line in result.stdout.splitlines():
            if line.startswith('PASS:'):
                print(line, flush=True)

    def ready(self, server, port):
        p, log = server
        self.wait_log(p,log,'Shop server ready at port ')
        self.test('probe',port,timeout=15)

    def rejected(self, server, message):
        p, log = server
        code = p.wait(timeout=20)
        if code == 0 or message not in log.read_text(errors='replace'):
            raise AssertionError('Expected startup failure: ' + message)
        print('PASS: startup rejects ' + message, flush=True)

    def cli(self, address):
        commands = 'LIST\nGET 001\nGET 999\nGET abc\nGET\nBOGUS\nCART\nADD 001\nADD 001\nADD 002\nCART\nREMOVE 001\nCART\nREMOVE 001\nREMOVE 001\nADD 999\nREMOVE 002\nCART\nEXIT\n'
        result = subprocess.run(['java','-cp',self.cp,'client.ShopClient', address], input=commands, text=True, capture_output=True, timeout=40, cwd=ROOT)
        expected = ['Keyboard','Mouse','Monitor','Product not found: 999','Product not found: abc','Usage: GET <id>','Unknown command.','Your cart is empty.','Product added.','Product removed.','001 x2','002 x1','Total: R$ 380.00','Total: R$ 230.00','Product is not in your cart.','Product not found.']
        if result.returncode or any(x not in result.stdout for x in expected) or result.stdout.count('Your cart is empty.') != 2 or 'Request failed:' in result.stdout:
            raise AssertionError('CLI smoke test failed:\n'+result.stdout+'\n'+result.stderr)
        print('PASS: CLI commands, validation, displayed totals and EXIT', flush=True)

    def run(self):
        self.compile()
        zk1, address1 = self.zk('zk-single')
        port1 = free_port()
        single = self.server('single',address1,port1)
        self.ready(single,port1)
        print('PASS: default one-server barrier',flush=True)
        self.rejected(self.server('zero',address1,free_port(),0),'Barrier size must be positive')
        self.rejected(self.server('negative',address1,free_port(),-1),'Barrier size must be positive')
        self.stop(single[0]); self.stop(zk1)

        # Each scenario gets an isolated ZooKeeper runtime; no existing data is touched.
        zk2, address = self.zk('zk-multi')
        port_a,port_b,port_c = set_distinct_ports(3)
        failed = self.server('failed-participant',address,port_a,2)
        self.wait_log(*failed,'[BARRIER] Waiting: 1/2 servers.')
        if open_port(port_a):
            raise AssertionError('RMI must not listen before barrier release')
        self.rejected(self.server('inconsistent',address,free_port(),3),'Servers have different barrier sizes')
        self.stop(failed[0],abrupt=True)
        self.test('participants',address,0,timeout=35)
        print('PASS: killed participant disappears before barrier opens',flush=True)
        a = self.server('server-a',address,port_a,2)
        self.wait_log(*a,'[BARRIER] Waiting: 1/2 servers.')
        self.test('participants',address,1)
        if open_port(port_a):
            raise AssertionError('RMI must not listen before barrier release')
        b = self.server('server-b',address,port_b,2)
        self.ready(a,port_a); self.ready(b,port_b)
        self.test('discovery', address, port_a, port_b)
        print('PASS: fresh runtime resets barrier; two participants release it',flush=True)
        c = self.server('late-joiner',address,port_c,2)
        self.ready(c,port_c)
        self.test('discovery', address, port_a, port_b, port_c)
        self.wait_log(*c,'[BARRIER] Already released.')
        self.stop(c[0])
        self.test('discovery', address, port_a, port_b)
        print('PASS: third server bypasses released barrier',flush=True)
        self.cli(address)
        self.test('rmi',port_a,port_b,address,timeout=120)
        self.test('locks',address,timeout=120)
        self.test('queue', address, timeout=120)
        self.test('orders', port_a, port_b, address, timeout=120)
        self.test('orders', port_a, port_b, address, timeout=120)
        self.test('competing-orders', port_a, port_b, timeout=120)
        root = '/ce_shop/locks/process-crash-test'
        owner = self.spawn('lock-owner',['java','-cp',self.cp,'IntegrationTests','hold-lock',address,root])
        self.wait_log(*owner,'TEST LOCK HELD')
        successor = self.spawn('lock-successor',['java','-cp',self.cp,'IntegrationTests','wait-lock',address,root])
        self.wait_log(*successor,'[LOCK] Waiting:')
        self.stop(owner[0],abrupt=True)
        if successor[0].wait(timeout=30) != 0 or 'PASS: successor acquired lock' not in successor[1].read_text(errors='replace'):
            raise AssertionError('Successor failed to acquire lock after owner process was killed')
        print('PASS: abrupt owner process failure, session expiration and lock handoff',flush=True)
        # Wait for both servers to participate.
        self.wait_log(*a, '[ELECTION] Role:')
        self.wait_log(*b, '[ELECTION] Role:')

        a_leader = '[ELECTION] Role: LEADER' in \
            a[1].read_text(errors='replace')

        b_leader = '[ELECTION] Role: LEADER' in \
            b[1].read_text(errors='replace')

        if a_leader == b_leader:
            raise AssertionError(
                'Exactly one server must be leader'
            )

        if a_leader:
            leader, leader_port = a, port_a
            follower, follower_port = b, port_b
        else:
            leader, leader_port = b, port_b
            follower, follower_port = a, port_a

        self.test(
            'election', address, 2, leader_port
        )

        self.stop(leader[0], abrupt=True)

        self.wait_log(
            *follower, '[ELECTION] Role: LEADER'
        )

        self.test(
            'election', address, 1, follower_port
        )

        self.test('probe', follower_port)
        self.test('discovery', address, follower_port)
        self.test(
            'pending-order', address, follower_port
        )

        print(
            'PASS: leader failure and automatic election',
            flush=True
        )

        self.stop(follower[0])
        restarted = self.server('restarted',address,port_a,2)
        self.ready(restarted,port_a)
        self.wait_log(*restarted,'[BARRIER] Already released.')
        self.test('persist',port_a)
        print('PASS: restarted server bypasses released barrier even with no peers',flush=True)
        print('\nALL AUTOMATED TESTS PASSED',flush=True)


def set_distinct_ports(n):
    ports=set()
    while len(ports)<n:
        ports.add(free_port())
    return tuple(sorted(ports))


def main():
    home = os.environ.get('ZK_HOME')
    if not home or not (Path(home) / 'lib').is_dir():
        sys.exit('Set ZK_HOME to an Apache ZooKeeper installation containing lib/.')
    if not all(shutil.which(cmd) for cmd in ('java','javac')):
        sys.exit('A Java JDK (java and javac) must be available on PATH.')
    if not (ROOT / 'src/server/ShopServer.java').is_file():
        sys.exit('Place tests/ in the ce_shop repository root.')
    with tempfile.TemporaryDirectory(prefix='ce-shop-tests-') as directory:
        suite = Suite(directory,Path(home).expanduser().resolve())
        try:
            suite.run()
        except (Exception,KeyboardInterrupt):
            suite.show_logs()
            raise
        finally:
            suite.cleanup()


if __name__=='__main__':
    main()
