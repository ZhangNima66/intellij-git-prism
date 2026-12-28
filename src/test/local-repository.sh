#!/bin/bash
# 用隔离目录验证真实构建产物。需要本地签名配置，参数原样传给 Gradle。
set -euo pipefail
cd "$(dirname "$0")/../.."
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
export GIT_PRISM_REPOSITORY_DIR="$scratch/Git Prism 本地仓库"
./gradlew buildPlugin "$@"
python3 - "$GIT_PRISM_REPOSITORY_DIR" <<'PY'
import io
import pathlib
import sys
import urllib.parse
import xml.etree.ElementTree as ET
import zipfile

repo = pathlib.Path(sys.argv[1])
index = repo / "updatePlugins.xml"
entry, = ET.parse(index).findall("plugin")
url = urllib.parse.urlsplit(entry.attrib["url"])
assert url.scheme == "file" and not url.netloc
archive = pathlib.Path(urllib.parse.unquote(url.path))
assert archive.parent == repo
assert archive.name == f"git-prism-{entry.attrib['version']}-signed.zip"
assert archive.read_bytes() == (pathlib.Path("build/distributions") / archive.name).read_bytes()
assert set(repo.iterdir()) == {archive, index}
with zipfile.ZipFile(archive) as package:
    main, = [p for p in package.namelist() if p.endswith(".jar") and "searchableOptions" not in p]
    with zipfile.ZipFile(io.BytesIO(package.read(main))) as jar:
        plugin = ET.fromstring(jar.read("META-INF/plugin.xml"))
for key in ["id", "version"]:
    assert entry.attrib[key] == plugin.findtext(key)
assert entry.find("idea-version").attrib == plugin.find("idea-version").attrib
print("Local repository OK", archive.name)
PY

# 即使已有同名签名包，跳过验签也不能发布旧包。
mv "$GIT_PRISM_REPOSITORY_DIR" "$scratch/verified"
./gradlew buildPlugin -x verifyPluginSignature "$@"
test ! -e "$GIT_PRISM_REPOSITORY_DIR/updatePlugins.xml"
