# i18n-check.py: the app texts (Tr.t("...") literals, joined pieces too) against assets/i18n/*.tsv: missing and
# unused entries per language. I18N_JSON=<file>: the keys and the missing lists as JSON.
import re,os,glob,sys,json
src='/root/factorio-native/android/app/src/main/java/com/factorynative'
def jstr(lit):  # Java literal body -> str
    out=[];i=0
    while i<len(lit):
        c=lit[i]
        if c=='\\':
            n=lit[i+1]
            if n=='u': out.append(chr(int(lit[i+2:i+6],16))); i+=6; continue
            out.append({'n':'\n','t':'\t','"':'"',"'":"'",'\\':'\\','r':'\r'}.get(n,n)); i+=2; continue
        out.append(c); i+=1
    return ''.join(out)
keys={}; dynamic=0
lit=r'"((?:[^"\\]|\\.)*)"'
for f in glob.glob(src+'/*.java'):
    t=open(f).read()
    for m in re.finditer(r'Tr\.t\(',t):
        i=m.end(); depth=1; j=i; ins=False
        while j<len(t) and depth:
            c=t[j]
            if ins:
                if c=='\\': j+=2; continue
                if c=='"': ins=False
            else:
                if c=='"': ins=True
                elif c=='(': depth+=1
                elif c==')': depth-=1
            j+=1
        arg=t[i:j-1]
        parts=re.fullmatch(r'\s*'+lit+r'(\s*\+\s*'+lit+r')*\s*',arg,re.S)
        if not parts: dynamic+=1; continue
        k=''.join(jstr(x) for x in re.findall(lit,arg))
        keys.setdefault(k,os.path.basename(f))
d='/root/factorio-native/android/app/src/main/assets/i18n'
res={}
for lang in sorted(glob.glob(d+'/*.tsv')):
    tr={}
    for line in open(lang,encoding='utf8'):
        line=line.rstrip('\n')
        if line.startswith('#'): continue
        p=line.split('\t',1)
        if len(p)==2 and p[0]: tr[p[0].replace('\\n','\n').replace('\\t','\t')]=p[1]
    miss=sorted(k for k in keys if k not in tr and re.search('[А-Яа-яЁё]',k))
    unused=[k for k in tr if k not in keys]
    res[os.path.basename(lang)]=miss
    print(os.path.basename(lang),'entries',len(tr),'missing',len(miss),'unused',len(unused))
print('keys',len(keys),'dynamic calls',dynamic)
# texts translated through a variable (style names, templates, presets): literals of the code that en.tsv has
en={}
for line in open(d+'/en.tsv',encoding='utf8'):
    p=line.rstrip('\n').split('\t',1)
    if len(p)==2: en[p[0].replace('\\n','\n').replace('\\t','\t')]=p[1]
code=''.join(open(f).read() for f in glob.glob(src+'/*.java'))
ind=[k for k in en if k not in keys and ('"'+k.replace('\n','\\n')+'"') in code]
for lang in sorted(glob.glob(d+'/*.tsv')):
    tr=set()
    for line in open(lang,encoding='utf8'):
        p=line.rstrip('\n').split('\t',1)
        if len(p)==2: tr.add(p[0].replace('\\n','\n').replace('\\t','\t'))
    miss=[k for k in ind if k not in tr]
    if miss: print(os.path.basename(lang),'indirect missing',len(miss),miss[:5])
print('indirect texts',len(ind))
out=os.environ.get('I18N_JSON')
if out: json.dump({'keys':keys,'missing':res},open(out,'w'),ensure_ascii=False)
