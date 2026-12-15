from pathlib import Path
import re,subprocess,shutil
p=Path("root/data/data/com.termux/files/usr")
dest=Path("stage")
libs={x.name:x for x in p.rglob('*.so*') if x.is_file()}
seen=set()
def add(f,name):
 if name in seen:return
 seen.add(name)
 out=dest/name
 out.parent.mkdir(parents=True,exist_ok=True)
 shutil.copy(f,out)
 for dep in re.findall(r'NEEDED.*?\[(.*?)\]',subprocess.check_output(['readelf','-d',f],text=True)):
  if dep in ('libm.so','libc.so','libdl.so','liblog.so'):continue
  if dep in libs:add(libs[dep],'lib/'+dep)
  else:raise RuntimeError('Missing dependency: '+dep)
add(p/'bin/swift-frontend','bin/swift-frontend')
add(p/'bin/lld','bin/ld64.lld')
add(p/'lib/swift/host/plugins/libObservationMacros.so','lib/libObservationMacros.so')
add(p/'lib/swift/host/libSwiftInProcPluginServer.so','lib/libSwiftInProcPluginServer.so')
add(p/'bin/clang','lib/libclang.so')
