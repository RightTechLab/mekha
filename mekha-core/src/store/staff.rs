//! The people who work the till. A PIN belongs to a person, and the platform keeps it, not this file.

use rusqlite::{OptionalExtension, params};

use super::{Result, Store, StoreError, parse_enum};
use crate::model::{Role, Staff, StaffId};

const COLUMNS: &str = "id, name, role, active";

fn row(r: &rusqlite::Row) -> rusqlite::Result<(String, String, String, bool)> {
    Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))
}

fn parse((id, name, role, active): (String, String, String, bool)) -> Result<Staff> {
    Ok(Staff { id: StaffId(id), name, role: parse_enum("staff", "role", role, Role::parse)?, active })
}

impl Store {
    /// Owners first, then in the order they were added.
    pub fn staff(&self) -> Result<Vec<Staff>> {
        let mut st = self.conn.prepare(&format!("SELECT {COLUMNS} FROM staff ORDER BY role = 'owner' DESC, created_at, rowid"))?;
        let rows = st.query_map([], row)?.collect::<rusqlite::Result<Vec<_>>>()?;
        rows.into_iter().map(parse).collect()
    }

    pub fn staff_member(&self, id: &StaffId) -> Result<Option<Staff>> {
        let found = self.conn.query_row(&format!("SELECT {COLUMNS} FROM staff WHERE id = ?1"), [id.as_str()], row).optional()?;
        found.map(parse).transpose()
    }

    pub fn add_staff(&mut self, name: &str, role: Role) -> Result<StaffId> {
        let name = self.free_name(name, None)?;
        let id: String = self.conn.query_row("SELECT lower(hex(randomblob(16)))", [], |r| r.get(0))?;
        self.conn.execute("INSERT INTO staff (id, name, role, active) VALUES (?1, ?2, ?3, 1)", params![id, name, role.as_str()])?;
        Ok(StaffId(id))
    }

    pub fn rename_staff(&mut self, id: &StaffId, name: &str) -> Result<()> {
        let name = self.free_name(name, Some(id))?;
        self.conn.execute("UPDATE staff SET name = ?2 WHERE id = ?1", params![id.as_str(), name])?;
        Ok(())
    }

    /// Refuses to turn off the last active owner, who is the only one who can turn anyone back on.
    pub fn set_staff_active(&mut self, id: &StaffId, active: bool) -> Result<()> {
        let member = self.staff_member(id)?.ok_or_else(|| StoreError::Invalid("ไม่พบพนักงานคนนี้".into()))?;
        if !active && member.role == Role::Owner {
            let owners: u32 = self.conn.query_row("SELECT COUNT(*) FROM staff WHERE role = 'owner' AND active = 1", [], |r| r.get(0))?;
            if member.active && owners <= 1 {
                return Err(StoreError::Invalid("ต้องมีเจ้าของร้านที่ใช้งานอยู่อย่างน้อยหนึ่งคน".into()));
            }
        }
        self.conn.execute("UPDATE staff SET active = ?2 WHERE id = ?1", params![id.as_str(), active])?;
        Ok(())
    }

    /// The trimmed name, if no one else has it. The lock screen tells people apart by name.
    fn free_name(&self, name: &str, except: Option<&StaffId>) -> Result<String> {
        let name = name.trim();
        if name.is_empty() {
            return Err(StoreError::Invalid("ใส่ชื่อพนักงาน".into()));
        }
        let taken: bool = self.conn.query_row(
            "SELECT EXISTS (SELECT 1 FROM staff WHERE name = ?1 AND id != ?2)",
            params![name, except.map(StaffId::as_str).unwrap_or("")],
            |r| r.get(0),
        )?;
        if taken {
            return Err(StoreError::Invalid(format!("มีพนักงานชื่อ {name} แล้ว")));
        }
        Ok(name.to_string())
    }
}
