# Maintainer: ItsMeSamey
pkgname=itsmesamey.mycal
pkgver=0.1.0
pkgrel=1
pkgdesc='Native calendar with events, reminders and MySync integration'
arch=('x86_64')
url='https://github.com/ItsMeSamey/mycal'
# The linked shared UI and included MySync API retain their upstream terms.
license=('Apache-2.0' 'MIT')
depends=('glibc' 'libgcc' 'libstdc++' 'libglvnd' 'qt6-base' 'qt6-svg' 'kconfig>=6.23'
         'hicolor-icon-theme' 'libmysync.so=1-64' 'mysync-client-abi=1'
         'mysync-ore1-resource=1')
makedepends=('cmake' 'ninja' 'gcc' 'git')
options=('strip' '!debug' '!lto')
_desktop_ui=93f2a8da199f1fcaa49b5b344bd9655dd8389e0c
source=("mycal-desktop-ui-$_desktop_ui.tar")
sha256sums=('388143a70689d189dd313f626075fc79daa81bec48ee088d0177dc727f099720')

# Build from the checked-out repository and its exact pinned dependencies.
# No implicit dependency fetching, mutable branch tracking or copied binaries.
_verify_sources() {
    local module expected actual
    for module in mysync; do
        expected=$(git -C "$startdir" rev-parse "HEAD:$module") || return 1
        actual=$(git -C "$startdir/$module" rev-parse HEAD) || return 1
        [[ "$actual" == "$expected" ]] || return 1
        git -C "$startdir/$module" diff --quiet HEAD -- || return 1
        [[ -z "$(git -C "$startdir/$module" ls-files --others --exclude-standard)" ]] || return 1
    done
}

build() {
    _verify_sources || return 1
    cmake -S "$startdir/desktop" -B "$srcdir/mycal-desktop-build" -G Ninja \
        -DCMAKE_BUILD_TYPE=Release -DMYCAL_DESKTOP_UI_ROOT="$srcdir/widgets"
    cmake --build "$srcdir/mycal-desktop-build" --config Release --parallel "${MYCAL_BUILD_JOBS:-1}"
}

check() {
    QT_QPA_PLATFORM=offscreen ctest --test-dir "$srcdir/mycal-desktop-build" -C Release --output-on-failure
}

package() {
    _verify_sources || return 1
    # This exact spelling is the current MySync authenticated desktop identity.
    # Do not introduce an alias: a rename must be coordinated with the provider.
    DESTDIR="$pkgdir" cmake --install "$srcdir/mycal-desktop-build" --prefix /usr --config Release
    [[ -x "$pkgdir/usr/bin/MyCal" ]] || return 1
    install -Dm644 "$srcdir/widgets/LICENSE.txt" "$pkgdir/usr/share/licenses/$pkgname/SmallThingz-UI-Apache-2.0.txt"
    install -Dm644 "$srcdir/widgets/qt/include/smallthingz/LICENSE-myted" "$pkgdir/usr/share/licenses/$pkgname/Shared-Qt-MyTed-MIT.txt"
    install -Dm644 "$srcdir/widgets/qt/licenses/MyVid-MIT.txt" "$pkgdir/usr/share/licenses/$pkgname/Shared-Qt-MyVid-MIT.txt"
    install -Dm644 "$startdir/mysync/LICENSE" "$pkgdir/usr/share/licenses/$pkgname/MySync-MIT.txt"
}
