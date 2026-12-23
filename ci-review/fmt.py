def FMT(e):
    if e[1]=='P': return f'P\t{e[0]}\t{e[3]}\t{e[2]}'
    return f'{e[1]}\t{e[0]}\t{e[2][0]}\t{e[2][1]}'
def write(pl,ev):
    ev.sort(key=lambda e:e[0])
    open('b.txt','w').write('# AA_NAVI 1\n[places]\n'+pl+'\n[events]\n'+'\n'.join(map(FMT,ev))+'\n')
    adb('push','b.txt','/sdcard/Download/aa_navi_backup.txt')
