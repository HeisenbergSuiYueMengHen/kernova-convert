"""Validate, package or publish Kernova Convert. Only the app may be released."""
import argparse, hashlib, json, os, re, shutil, subprocess
from pathlib import Path
from urllib.parse import quote

OWNER = 'HeisenbergSuiYueMengHen'
REPO = OWNER+'/kernova-convert'
TOOLS = Path(os.getenv("ANDROID_HOME", str(Path.home()/"Library/Android/sdk")))/"build-tools/36.0.0"

def require(ok, message):
    if not ok:
        raise ValueError(message)

def cmd(*args):
    return subprocess.check_output(args,text=True,timeout=60).strip()

def code(v):
    require(re.fullmatch(r'0\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})',v),'只允许规范的 0.y.z 版本')
    _,y,z=map(int,v.split('.'))
    require(y or z,'版本号不能为零')
    return y*10000+z*10

def identity():
    require(cmd('gh','api','user','--jq','.id')=='334146154','账号错误')
    repo=json.loads(cmd('gh','api','repos/'+REPO))
    require(repo['id']==1519431656 and repo['owner']['id']==334146154 and
            repo['visibility']=='public' and repo['permissions']['push'],'目标仓库错误')
    require(cmd('git','remote','get-url','origin')==f'https://github.com/{REPO}.git','远端不符')

def product():
    c=json.loads(Path('product.json').read_text())
    require(c['package']=='com.kernova.convert' and c['prefix']=='Kernova-Convert' and
            c['repository']==REPO and c['repositoryId']==1519431656,'拒绝错误的产品信息')
    return c

def check():
    c=product()
    v=Path('VERSION').read_text().strip()
    require(code(v)>30000 and '## '+v in Path('CHANGELOG.md').read_text().splitlines(),'版本或变更记录不符')
    ui=Path('app/src/main/java/com/kernova/convert/Tasks.kt').read_text()
    require(REPO in ui and c['prefix'] in ui,'更新源与产品不匹配')
    for name in ['kui','updates']:
        path='dependencies/'+name
        require(cmd('git','config','-f','.gitmodules','submodule.'+path+'.url')==
                f'https://github.com/{OWNER}/kernova-{name}.git','依赖源不符')
        require(cmd('git','ls-files','-s',path).split()[1]==cmd('git','-C',path,'rev-parse','HEAD'),'依赖未锁定')
    previous=os.getenv('BASE','')
    if re.fullmatch('[0-9a-f]{40}',previous) and previous!='0'*40:
        require(code(cmd('git','show',previous+':VERSION'))<=code(v),'不允许版本号回退')
    ref=os.getenv('GITHUB_REF','')
    require(not ref.startswith('refs/tags/') or ref=='refs/tags/v'+v,'标签与版本不符')
    for t in cmd('git','tag','-l','v*').splitlines():
        require(code(t[1:])<=code(v),'版本落后于已发布标签')
    print(REPO,v,code(v),flush=True)
    return v

def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda:f.read(1024*1024), b''):
            digest.update(block)
    return digest.hexdigest()

def package(v, head):
    products = {product()['package']: product()}
    out = Path('build/distribution')/v
    out.mkdir(parents=True, exist_ok=True)
    assets = {}
    records = {}
    for apk in sorted(Path('app').glob('build/outputs/apk/preview/*.apk')):
        info = cmd(str(TOOLS/'aapt'),'dump','badging',str(apk))
        pkg,number,name = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",info).groups()
        conf = products[pkg]
        require(pkg not in records and name==v and int(number)==code(v),'APK 版本不符或重复')
        require(f"sdkVersion:'{conf['minSdk']}'" in info and 'application-debuggable' not in info,'最低系统或调试标志不符')
        signer=cmd(str(TOOLS/'apksigner'),'verify','--print-certs',str(apk))
        require(re.findall(r'certificate SHA-256 digest: ([a-f0-9]+)',signer)==[conf['previewCert']],'签名不符')
        target = out/f"{conf['prefix']}-{v}.apk"
        shutil.copyfile(apk,target)
        assets[target] = sha(target)
        records[pkg] = dict(asset=target.name, minSdk=conf['minSdk'], signer=conf['previewCert'],
                            sha256=assets[target], bytes=target.stat().st_size)
    require(set(records)==set(products) and records,'APK 不齐')
    manifest=out/'updates.json'
    manifest.write_text(json.dumps(dict(schema=1,channel='preview',commit=head,version=v,
            versionCode=code(v),products=records),sort_keys=True,indent=2)+'\n')
    assets[manifest]=sha(manifest)
    sums=out/'SHA256SUMS'
    sums.write_text(''.join(f'{digest}  {file.name}\n' for file,digest in assets.items()))
    assets[sums]=sha(sums)
    print(out, list(records), flush=True)
    return assets

def upload_asset(api,tag,file,digest):
    """Resume by asset. Never overwrite mismatching assets or redirect credentials."""
    for attempt in range(3):
        current=json.loads(cmd('gh','api',api))
        require(current['draft'] and current['tag_name']==tag,'草稿状态变化')
        previous=next((a for a in current['assets'] if a['name']==file.name),None)
        if previous:
            require(previous['state']=='uploaded' and previous.get('digest')==digest and
                    previous['size']==file.stat().st_size,'草稿资产与当前构建不符')
            return
        print('上传',file.name,flush=True)
        auth=subprocess.check_output(['gh','auth','token','-h','github.com','--user',OWNER]).strip()
        url=f'https://uploads.github.com/{api}/assets?name={quote(file.name)}'
        result=subprocess.run(['curl','-q','--silent','--show-error','--fail','--connect-timeout','18',
              '--max-time','360','--header','@-','--header','Expect:','--header',
              'Content-Type: application/octet-stream','--data-binary','@'+str(file),url],
              input=b'Authorization: Bearer '+auth+b'\n', stdout=subprocess.PIPE)
        if result.returncode==0:
            require(json.loads(result.stdout).get('digest')==digest,'上传摘要不符')
            return
        if attempt==2:
            result.check_returncode()

def publish(v,head,assets):
    tag='v'+v
    identity()
    require(cmd('git','remote','get-url','origin')==f'https://github.com/{REPO}.git','推送地址不符')
    require(cmd('git','cat-file','-t',tag)=='tag' and cmd('git','rev-parse',tag+'^{commit}')==head,'标签不符')
    for ref in (tag,'main'):
        require(cmd('gh','api',f'repos/{REPO}/commits/{ref}','--jq','.sha')==head,'远端版本不符')
    runs=json.loads(cmd('gh','run','list','--repo',REPO,'--workflow','verify.yml','--commit',head,
                        '--event','push','--json','headBranch,conclusion'))
    for branch in ('main',tag):
        matches=[r for r in runs if r['headBranch']==branch]
        require(matches and matches[0]['conclusion']=='success','CI 尚未通过 '+branch)
    rows=json.loads(cmd('gh','api',f'repos/{REPO}/releases?per_page=100'))
    require(all(r['draft'] or r['prerelease'] or (r['tag_name'].startswith('v') and
                code(r['tag_name'][1:])<code(v)) for r in rows),'已发布过相同或更高版本')
    draft = next((r for r in rows if r['tag_name']==tag),None)
    if draft is None:
        notes=Path('CHANGELOG.md').read_text().split('## '+v+'\n',1)[1].split('\n## ',1)[0].strip()
        request=dict(tag_name=tag,name=f'Kernova Convert {v} · Android 预览版',body=notes,
                     draft=True,prerelease=False,target_commitish='main')
        draft=json.loads(subprocess.check_output(
            ['gh','api','--method','POST',f'repos/{REPO}/releases','--input','-'],
            input=json.dumps(request),text=True,timeout=45))
    require(draft['draft'] and not draft['prerelease'],'拒绝覆盖已发布版本')
    release_id=draft['id']
    api=f'repos/{REPO}/releases/{release_id}'
    expected={file.name:'sha256:'+digest for file,digest in assets.items()}
    for file in assets:
        upload_asset(api,tag,file,expected[file.name])
    final=json.loads(cmd('gh','api',api))
    require(final['draft'] and final['tag_name']==tag and len(final['assets'])==len(expected) and
            {a['name']:a.get('digest') for a in final['assets'] if a['state']=='uploaded'}==expected,
            'GitHub 资产摘要或状态不符，保留草稿')
    identity()
    result=json.loads(subprocess.check_output(['gh','api','--method','PATCH',api,
        '-F','draft=false','-f','make_latest=true'],text=True,timeout=45))
    require(result['tag_name']==tag and not result['draft'],'请核实远端发布状态')
    actual=json.loads(cmd('gh','api',f'repos/{REPO}/releases/latest'))
    require(actual['id']==result['id'] and {a['name']:a['digest'] for a in actual['assets']}==expected,'发布回读不一致')
    print(result['html_url'])

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['check','package','publish'])
    action=parser.parse_args().action
    v=check()
    if action!='check':
        require(not cmd('git','status','--porcelain'),'需要干净工作树')
        head=cmd('git','rev-parse','HEAD')
        subprocess.run(['./gradlew',':app:testDebugUnitTest',':updates:testDebugUnitTest',
                        ':app:assemblePreview',':app:lintDebug',':updates:lintDebug'],check=True)
        require(not cmd('git','status','--porcelain') and cmd('git','rev-parse','HEAD')==head,'构建期间出现变更')
        output=package(v,head)
        if action=='publish':
            publish(v,head,output)
