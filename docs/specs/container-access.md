# Container access

Planned for the profile and transfer milestone. [Release criteria](../release/criteria.md#profile-and-transfer-gate)

## Opening a chest

| Player | ShareControl behavior |
| --- | --- |
| Creative, without the chest-access bypass | Deny the open attempt. The chest interface stays closed. |
| Creative, with the bypass | Allow the open attempt to proceed through the usual server and plugin checks. |
| Survival | Leave the open attempt to the usual server and plugin checks. |

Verify all three cases under the [profile and transfer gate](../release/criteria.md#profile-and-transfer-gate).
