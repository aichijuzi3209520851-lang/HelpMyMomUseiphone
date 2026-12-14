import zipfile, sys, re
p = r"app/build/outputs/apk/release/app-release.apk"
z = zipfile.ZipFile(p)
blob = b''
for n in z.namelist():
    if n.endswith('.dex'):
        blob += z.read(n)
def has(s):
    return s.encode('utf-8') in blob
print("含新文案 把这6个数字告诉对方:", has("把这 6 个数字告诉对方"))
print("含旧文案 把这6个数字告诉儿子:", has("把这 6 个数字告诉儿子"))
print("含旧文案 儿子想帮你看屏幕:", has("儿子想帮你看屏幕"))
print("含新文案 对方想帮你看屏幕:", has("对方想帮你看屏幕"))
print("dex 字节数:", len(blob))