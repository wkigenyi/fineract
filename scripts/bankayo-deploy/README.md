# Deploying bankayo to production

A push to `bankayo` starts [the workflow](../../.github/workflows/deploy-bankayo.yml):

1. GitHub builds one JAR, runs the unit tests, starts that JAR on an empty MariaDB, and runs the
   share, transfer and standing instruction integration tests against it.
2. The run waits. Open it on GitHub and choose **Review deployments**, then **Approve and deploy**,
   at a time when Fineract can be down for 15 minutes or more. The backup takes most of that.
3. The VM stops Fineract, runs the nightly backup script `/opt/backup_dir/backup.sh`, swaps the JAR, starts Fineract and waits until it
   is healthy.

## If a new version does not start

- **The database structure is unchanged:** the VM puts the previous JAR back and starts it.
- **A migration has already changed the database:** Fineract stays stopped, because old code on a
  changed database could damage members' data. Log in to the VM and follow the message in the run.

Either way the run on GitHub fails, so you get the usual email.

## Backups

The backup script is the trusted method for the tenant databases. A deploy calls it and then checks that
it wrote a complete dump of every tenant that Fineract knows; without that, nothing is deployed. After
adding a tenant to Fineract, add it to the script too. The script leaves out the tenant list
(`fineract_tenants`), so the deploy backs that up itself.

Files on the VM, in `/var/lib/bankayo-deploy` (root only): `backups/` (the tenant list, and the names of
the tenant dumps of each deploy), `jars/` (replaced versions), `logs/` and `history`.

To undo a change that started well but is wrong, revert the commit and push. Do not restore a backup
for that: it would erase everything entered since.

## One-time setup

Do these in order. The repository is public, so the approval rule must exist before the secrets do.

1. **First upgrade by hand.** The VM refuses to deploy until production runs the 1.17 version of
   bankayo. That upgrade needs JDK 25 and a one-off database clean-up.
2. **GitHub environment.** Settings > Environments > New environment `production`. Turn on
   *Required reviewers* and add yourself. Under *Deployment branches and tags*, allow only `bankayo`.
3. **Deploy key.** On your PC: `ssh-keygen -t ed25519 -N "" -C github-actions -f bankayo-deploy-key`
4. **VM.** Copy this folder to the VM and run `sudo ./install.sh "<contents of bankayo-deploy-key.pub>"`.
   Fill in `/etc/bankayo-deploy/deploy.conf` and `db.cnf`, then run `sudo bankayo-deploy check` and
   `sudo bankayo-deploy backup-test`, which runs the backup without stopping Fineract.
   `look.sh` reports the values to use.
5. **Secrets**, in the `production` environment, not in the repository secrets:

   | Secret | Value |
   |---|---|
   | `VM_HOST` | address of the VM |
   | `VM_PORT` | SSH port; leave it out for 22 |
   | `VM_SSH_KEY` | contents of `bankayo-deploy-key`; delete the file afterwards |
   | `VM_KNOWN_HOSTS` | output of `ssh-keyscan -t ed25519 <address>` (add `-p <port>` if it is not 22). Compare its fingerprint with `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` on the VM |

6. **Test.** Actions > *Bankayo - build, test and deploy* > Run workflow > branch `bankayo`, action
   `check`. GitHub shows that button only when this workflow is on the default branch.

The key can only run `check` and `deploy` on the VM: no shell, no file access, no tunnels. The scripts
on the VM do not update themselves. After changing them, run `install.sh` again.
