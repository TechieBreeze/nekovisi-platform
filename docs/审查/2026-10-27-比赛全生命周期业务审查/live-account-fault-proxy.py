#!/usr/bin/env python3
"""Fault rules and request summaries only; no request bodies or credentials logged."""
import json, pathlib, threading, urllib.parse
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
import requests
import argparse
parser=argparse.ArgumentParser(description='Local test-only fault proxy; forwards to 127.0.0.1:80')
parser.add_argument('--work-dir',type=pathlib.Path,required=True)
ROOT=parser.parse_args().work_dir.resolve()
ROOT.mkdir(parents=True,exist_ok=True)
lock = threading.Lock()
class Proxy(BaseHTTPRequestHandler):
    def log_message(self, *args): pass
    def handle_request(self):
        body = self.rfile.read(int(self.headers.get('Content-Length','0')))
        fields = urllib.parse.parse_qs(body.decode('utf-8',errors='replace')) if 'x-www-form-urlencoded' in self.headers.get('Content-Type','') else {}
        identity = (fields.get('username') or fields.get('id') or [''])[0]
        fault = None
        with lock:
            file = ROOT/'fault.json'
            rule = json.loads(file.read_text()) if file.exists() else {}
            if self.command=='POST' and self.path==rule.get('path') and identity==rule.get('username') and rule.get('remaining',0)>0:
                fault=rule.get('mode');rule['remaining']-=1;file.write_text(json.dumps(rule))
        headers={k:v for k,v in self.headers.items() if k.lower() not in ['host','connection','content-length','accept-encoding']}
        headers['Host']='127.0.0.1';headers['Accept-Encoding']='identity'
        try:
            if fault=='before': status=503;data=b'Injected temporary failure before user creation';output={}
            else:
                result=requests.request(self.command,'http://127.0.0.1'+self.path,headers=headers,data=body,allow_redirects=False,timeout=70)
                status=result.status_code;data=result.content;output=result.headers
                if fault=='after' and result.ok:status=502;data=b'Injected lost success response';output={}
            self.send_response(status)
            for k,v in output.items():
                if k.lower() in ['content-length','transfer-encoding','connection','content-encoding']:continue
                if k.lower()=='location' and v.startswith('http://127.0.0.1/'):v=v.replace('http://127.0.0.1/','http://127.0.0.1:18081/',1)
                self.send_header(k,v)
            self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
            with lock:
                with (ROOT/'proxy-events.jsonl').open('a',encoding='utf-8') as stream:stream.write(json.dumps({'method':self.command,'path':self.path,'identity':identity,'status':status,'fault':fault})+'\n')
        except (BrokenPipeError,ConnectionResetError):pass
    do_GET=handle_request
    do_POST=handle_request
    do_PUT=handle_request
    do_DELETE=handle_request
ThreadingHTTPServer(('127.0.0.1',18081),Proxy).serve_forever()
