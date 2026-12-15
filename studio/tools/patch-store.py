"""Reapply Android changes from the pinned upstream tree on every build."""
import subprocess
from pathlib import Path

def upstream(path):
    return subprocess.check_output(["git","show","HEAD:"+str(path)],text=True)

# https://github.com/majd/ipatool/issues/704
runtime = Path("internal/store/emulator/runtime.go")
source = upstream(runtime)
needle = "r.selectedQueue = 0\n\tclear(r.callbacks)"
assert source.count(needle)==1
runtime.write_text(source.replace(needle, '''r.selectedQueue = 0
    // Recreate the interactive delegate when its callbacks are invalidated.
    delete(r.classes, "IPAToolStoreDelegate")
    clear(r.callbacks)'''))

# Distinguish an explicit zero price from a missing or null catalog field.
app = Path("pkg/appstore/app.go")
app.write_text(upstream(app).replace("type App struct {", 'type App struct {\n ExplicitFree bool `json:"explicitFree,omitempty"`'))
search = Path("pkg/appstore/appstore_search.go")
source = upstream(search).replace('Kind             string', 'CatalogPrice *float64 `json:"price"`\n Kind             string')
search.write_text(source.replace('platforms := item.Platforms','''if item.CatalogPrice != nil {
            item.Price = *item.CatalogPrice
            item.ExplicitFree = item.Price == 0
        }
        platforms := item.Platforms'''))

# No Arcade fallback and no implicit acceptance of agreements.
purchase = Path("pkg/appstore/appstore_purchase.go")
source = upstream(purchase)
a=source.index("if input.App.Price > 0")
b=source.index("type purchaseResult",a)
source=source[:a]+'''if !input.App.ExplicitFree || input.App.Price != 0 {
        return ErrLicenseRequired
    }
    return t.purchaseWithParams(&input.Account, input.App, guid, PricingParameterAppStore)
}

var ErrTermsRequired = errors.New("review terms in App Store")

'''+source[b:]
source=source.replace("storefrontRecovered, termsAccepted := false, false","storefrontRecovered := false")
a=source.index("if termsAccepted {")
b=source.index("\n\t\t}",a)
purchase.write_text(source[:a]+"return ErrTermsRequired"+source[b:])
