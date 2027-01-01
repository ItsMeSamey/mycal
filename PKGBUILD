# Maintainer: ItsMeSamey
pkgname=itsmesamey.mycal
pkgver=0.1.0
pkgrel=1
pkgdesc='Native calendar with events, reminders and MySync integration'
arch=('x86_64')
url='https://github.com/ItsMeSamey/mycal'
# The linked shared UI and included MySync API retain their upstream terms.
license=('Apache-2.0' 'MIT')
depends=('glibc' 'libgcc' 'libstdc++' 'libglvnd' 'qt6-base' 'qt6-svg'
         'hicolor-icon-theme' 'libmysync.so=1-64' 'mysync-client-abi=1'
         'mysync-ore1-resource=1')
makedepends=('cmake' 'ninja' 'gcc' 'git')
options=('strip' '!debug' '!lto')

# Build from the checked-out repository and its exact pinned dependencies.
# No implicit dependency fetching, mutable branch tracking or copied binaries.
_verify_sources() {
    local module expected actual
    for module in ui mysync; do
        expected=$(git -C "$startdir" rev-parse "HEAD:$module") || return 1
        actual=$(git -C "$startdir/$module" rev-parse HEAD) || return 1
        [[ "$actual" == "$expected" ]] || return 1
        git -C "$startdir/$module" diff --quiet HEAD -- || return 1
        [[ -z "$(git -C "$startdir/$module" ls-files --others --exclude-standard)" ]] || return 1
    done
}

build() {
    _verify_sources || return 1
    cmake -S "$startdir/desktop" -B "$startdir/build/desktop" -G Ninja \
        -DCMAKE_BUILD_TYPE=Release
    cmake --build "$startdir/build/desktop" --config Release --parallel "${MYCAL_BUILD_JOBS:-1}"
}

check() {
    QT_QPA_PLATFORM=offscreen ctest --test-dir "$startdir/build/desktop" -C Release --output-on-failure
}

package() {
    _verify_sources || return 1
    # This exact spelling is the current MySync authenticated desktop identity.
    # Do not introduce an alias: a rename must be coordinated with the provider.
    DESTDIR="$pkgdir" cmake --install "$startdir/build/desktop" --prefix /usr --config Release
    [[ -x "$pkgdir/usr/bin/MyCal" ]] || return 1
    install -Dm644 "$startdir/ui/LICENSE.txt" "$pkgdir/usr/share/licenses/$pkgname/SmallThingz-UI-Apache-2.0.txt"
    install -Dm644 "$startdir/ui/qt/include/smallthingz/LICENSE-myted" "$pkgdir/usr/share/licenses/$pkgname/Shared-Qt-MyTed-MIT.txt"
    install -Dm644 "$startdir/ui/qt/licenses/MyVid-MIT.txt" "$pkgdir/usr/share/licenses/$pkgname/Shared-Qt-MyVid-MIT.txt"
    install -Dm644 "$startdir/mysync/LICENSE" "$pkgdir/usr/share/licenses/$pkgname/MySync-MIT.txt"
}
