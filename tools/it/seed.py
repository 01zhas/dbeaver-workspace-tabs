"""Seeds the test profile: connections and the scripts bound to them. Usage: seed.py <project dir (General)>."""
import json, sys
p = sys.argv[1]
def c(name, typ, color=None):
    cfg = {"host": "db.invalid", "port": "5432", "database": "none", "url": "jdbc:postgresql://db.invalid:5432/none",
           "configurationType": "MANUAL", "type": typ, "auth-model": "native", "user": "nobody"}
    if color:
        cfg["color"] = color
    return {"provider": "postgresql", "driver": "postgres-jdbc", "name": name, "save-password": True, "configuration": cfg}
conn = {"it-pg": c("IT Postgres (unreachable)", "dev"), "it-dev": c("Local dev", "dev"), "it-test": c("Staging", "test"),
        "it-prod": c("Production", "prod"), "it-custom": c("Reporting (teal)", "dev", "0,150,136")}
json.dump({"folders": {}, "connections": conn}, open(f"{p}/.dbeaver/data-sources.json", "w"), indent=1)
bind = {"acceptance.sql": "it-pg", "second.sql": "it-pg", "col_dev.sql": "it-dev", "col_test.sql": "it-test",
        "col_prod.sql": "it-prod", "col_custom.sql": "it-custom"}
for n in list(bind) + ["col_none.sql"]:
    open(f"{p}/Scripts/{n}", "w").write("-- " + n + "\nselect 1;\n")
json.dump({"resources": {f"Scripts/{n}": {"default-datasource": d} for n, d in bind.items()}},
          open(f"{p}/.dbeaver/project-metadata.json", "w"), indent=1)
