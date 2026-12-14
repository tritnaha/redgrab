#!/usr/bin/env python3
"""Completes gradle/verification-metadata.xml after `./gradlew --write-verification-metadata sha256 ...`.

Gradle's own list leaves out files a clean machine downloads all the same: the descriptions (.pom, .module) of
library versions that a newer version replaces. A build on GitHub's runner then stops on them. This adds every
file found in a Gradle download folder that the list lacks, with its checksum.

The download folder has to be one that started empty, or it doesn't hold those files:
    GRADLE_USER_HOME=/some/empty/folder ./gradlew --write-verification-metadata sha256 --rerun-tasks \
        testDebugUnitTest assembleRelease assembleDebug assembleDebugAndroidTest
    python3 .github/scripts/pin-downloads.py /some/empty/folder
Then build once more from another empty folder, without --write-verification-metadata: it has to pass.
"""
import hashlib, os, re, sys

LIST = "gradle/verification-metadata.xml"
ORIGIN = "Downloaded on a clean machine; Gradle reads it but leaves it out of its own list (a version that a newer one replaces)"

def main(home):
    caches = os.path.join(home, "caches")
    roots = [os.path.join(caches, d, "files-2.1") for d in os.listdir(caches) if d.startswith("modules-")]
    text = open(LIST, encoding="utf8").read()
    have = {}
    for m in re.finditer(r'<component group="([^"]*)" name="([^"]*)" version="([^"]*)">(.*?)</component>', text, re.S):
        have[m.group(1, 2, 3)] = set(re.findall(r'<artifact name="([^"]*)"', m.group(4)))
    missing = {}
    for root in roots:
        for group in os.listdir(root):
            for name in os.listdir(os.path.join(root, group)):
                for version in os.listdir(os.path.join(root, group, name)):
                    at = os.path.join(root, group, name, version)
                    for sub in os.listdir(at):
                        for file in os.listdir(os.path.join(at, sub)):
                            if file.endswith(("-sources.jar", "-javadoc.jar")) or file in have.get((group, name, version), ()):
                                continue
                            with open(os.path.join(at, sub, file), "rb") as f:
                                missing.setdefault((group, name, version), {})[file] = hashlib.sha256(f.read()).hexdigest()
    new = ""
    for key, files in sorted(missing.items()):
        entries = "".join(f'         <artifact name="{f}">\n            <sha256 value="{s}" origin="{ORIGIN}"/>\n         </artifact>\n'
                          for f, s in sorted(files.items()))
        head = '      <component group="%s" name="%s" version="%s">\n' % key
        if key in have:
            end = text.index("      </component>\n", text.index(head))
            text = text[:end] + entries + text[end:]
        else:
            new += head + entries + "      </component>\n"
    assert text.count("   </components>\n") == 1
    open(LIST, "w", encoding="utf8").write(text.replace("   </components>\n", new + "   </components>\n"))
    print("added", sum(len(f) for f in missing.values()), "file(s) to", LIST)

if __name__ == "__main__":
    if len(sys.argv) != 2: sys.exit(__doc__)
    main(sys.argv[1])
