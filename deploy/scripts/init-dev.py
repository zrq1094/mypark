"""Initialize local development credentials once."""
from pathlib import Path
from secrets import token_urlsafe
import os


ROOT = Path(__file__).resolve().parents[2]
SETTINGS = ROOT / ".env"
PASSWORD_FILE = ROOT / ".runtime" / "admin-password.txt"


def write_private(path: Path, value: str) -> None:
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as file:
        file.write(value)


def prepare_source_config() -> None:
    """Restore missing ignored files on a new checkout, preserving existing credentials."""
    templates = {
        "parking-admin/.env": "parking-admin/.env.example",
        "parking-admin/.env.local": "parking-admin/.env.local.example",
        "parking-server/yudao-server/src/main/resources/application.yaml": "deploy/application.yaml.example",
        "parking-server/sql/mysql/ruoyi-vue-pro.sql": "parking-server/sql/mysql/ruoyi-vue-pro.sql.example",
    }
    for destination, template in templates.items():
        path = ROOT / destination
        if path.exists():
            continue
        content = (ROOT / template).read_text(encoding="utf-8")
        for marker in ("__DB_FIELD_KEY__", "__OAUTH_CLIENT_SECRET__", "__INITIAL_USER_PASSWORD__"):
            content = content.replace(marker, token_urlsafe(12))
        write_private(path, content)


def main() -> None:
    prepare_source_config()
    if SETTINGS.exists():
        print(".env already exists.")
        return

    import bcrypt

    PASSWORD_FILE.parent.mkdir(exist_ok=True)
    if PASSWORD_FILE.exists():
        admin_password = PASSWORD_FILE.read_text(encoding="utf-8").strip()
    else:
        admin_password = token_urlsafe(12)
        write_private(PASSWORD_FILE, admin_password + "\n")
    password_hash = bcrypt.hashpw(admin_password.encode(), bcrypt.gensalt(rounds=12)).decode()
    credentials = {
        name: token_urlsafe(30)
        for name in ("MYSQL_ROOT_PASSWORD", "MYSQL_PASSWORD", "REDIS_PASSWORD", "MQTT_PLATFORM_PASSWORD",
                     "MR_MQTT_CONFIG_KEY", "MQTT_HEALTH_PASSWORD", "SIM_ENTRY_PASSWORD", "SIM_EXIT_PASSWORD")
    }
    credentials["MR_ADMIN_PASSWORD_HASH"] = f"'{password_hash}'"
    settings = (ROOT / ".env.example").read_text(encoding="utf-8")
    for key, value in credentials.items():
        settings = settings.replace(f"\n{key}=\n", f"\n{key}={value}\n")
    write_private(SETTINGS, settings)
    print("Created .env and the local administrator password file in .runtime.")


if __name__ == "__main__":
    main()
